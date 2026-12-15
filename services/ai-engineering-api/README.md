# ai-engineering-api (KT document)

## 1. What this service does

A Spring Boot service that turns text into **embeddings** (lists of numbers that capture meaning), stores them in
**PostgreSQL + pgvector**, and finds documents **by meaning** instead of by exact words ("semantic search").
It is the *retrieval* half of RAG. There is **no LLM** in this service on purpose: it shows what search alone can do
before an LLM is added (the LLM side lives in [`services/ai-chat`](../ai-chat/README.md)).
A small `rag` package holds the first RAG lesson (an embed endpoint); the full retrieve-then-generate flow is not built yet.

| | |
|---|---|
| Java | 21 |
| Build | Maven (wrapper included: `./mvnw`, `mvnw.cmd`) |
| Spring Boot | 4.1.1 (Web MVC, Validation, Actuator, JDBC, Flyway) |
| Spring AI | 2.0.1 (`EmbeddingModel`, `VectorStore` / `PgVectorStore`, `Document`, `SearchRequest`) |
| Embedding model | all-MiniLM-L6-v2, a local ONNX model running inside the JVM (384 numbers per text) by default; OpenAI text-embedding-3-small (1536) opt-in |
| Database | PostgreSQL 17 + pgvector 0.8.7 (Docker), schema by Flyway |
| Tests | JUnit 5, Mockito, AssertJ, MockMvc (`@WebMvcTest`), Testcontainers (real pgvector) |

## 2. Architecture

```mermaid
flowchart LR
    Client[curl / Postman / scripts] --> C[Controllers<br/>Embedding, Document, Search, Rag]
    C -->|validated DTOs| S[Services<br/>EmbeddingService<br/>DocumentIngestionService<br/>SemanticSearchService<br/>RagService]
    S -->|embed text| EM[EmbeddingModel<br/>MiniLM ONNX in-process<br/>or OpenAI]
    S -->|add / similaritySearch| VS[VectorStore<br/>Spring AI PgVectorStore]
    VS -->|embeds text itself| EM
    VS -->|INSERT ... ON CONFLICT<br/>SELECT ... ORDER BY embedding <=> ?| DB[(PostgreSQL + pgvector<br/>documents_minilm_l6_v2)]
    S -->|read back a row| R[DocumentRepository<br/>plain SQL via JdbcClient]
    R --> DB
    C -.->|exceptions| X[ApiExceptionHandler<br/>400 / 404 / 503 / 500 problem+json]
    F[Flyway V1-V3] -.->|creates extension, tables, indexes| DB
    V[EmbeddingDimensionVerifier] -.->|startup: probe text, compare size| EM
```

| Component | What it does |
|---|---|
| **Controllers** (`controller/`) | Receive HTTP, validate the JSON body with Bean Validation (`@Valid` on DTOs in `controller/dto/`), call one service method, return the result. No business logic. |
| **`EmbeddingService`** | Calls the `EmbeddingModel` directly. Used for "show me the vector" and "compare these texts". Stores nothing. |
| **`DocumentIngestionService`** | Stores documents: hands text + metadata to `VectorStore.add(...)`, which embeds and writes them. Then reads the row back through `DocumentRepository`. |
| **`SemanticSearchService`** | Builds a `SearchRequest` (query, top-K, threshold, metadata filter) and calls `VectorStore.similaritySearch(...)`. Turns the results into ranked `SearchHit`s. |
| **`TextSimilarity`** | Plain-Java cosine similarity and a naive keyword overlap, so the maths is visible and testable. |
| **`EmbeddingModel`** (Spring AI) | The model that turns text into a vector. Local ONNX MiniLM by default, OpenAI with the `openai` profile. Our code only sees the interface. |
| **`VectorStore` / `PgVectorStore`** (Spring AI) | Writes and searches vectors in pgvector. It calls the `EmbeddingModel` itself, so the services never pass vectors around. |
| **`DocumentRepository`** | Plain SQL for what `VectorStore` hides: read one row by id with `vector_dims(embedding)` and our own `created_at`. |
| **`ApiExceptionHandler`** | Maps exceptions to RFC 9457 problem details and counts them in the `lab.api.errors` metric. |
| **`EmbeddingDimensionVerifier`** | At startup, embeds a probe text and refuses to start if the vector size differs from the configured one. |
| **`EmbeddingInfoContributor`** | Adds model name, dimensions and table to `/actuator/info`. |
| **`RagController` / `RagService`** (`rag/`) | RAG Lesson 0: a ping and a raw "embed this text" endpoint. Work in progress (section 6.7). |
| **Flyway** (`db/migration`) | Owns the schema: enables pgvector, creates one table per embedding model with its indexes. |

## 3. Project structure

```text
services/ai-engineering-api/
├── pom.xml                         Boot 4.1.1, Spring AI 2.0.1 BOM, transformers + openai + pgvector starters, Flyway, Testcontainers
├── requests.http                   ready-made requests for IntelliJ / VS Code
└── src/main/java/com/aiengineeringlab/api/
    ├── AiEngineeringApiApplication.java      main class; @ConfigurationPropertiesScan picks up EmbeddingProperties
    ├── controller/
    │   ├── EmbeddingController.java          POST /api/embeddings, POST /api/embeddings/similarity
    │   ├── DocumentController.java           POST /api/documents, POST /api/documents/batch, GET /api/documents/{id}
    │   ├── SearchController.java             POST /api/search
    │   └── dto/                              request records with validation rules
    │       ├── ApiLimits.java                all size limits in one place (text 8000, query 2000, topK 20, batch 100)
    │       ├── EmbeddingRequest.java         {text}
    │       ├── SimilarityRequest.java        {texts: 2..10}
    │       ├── CreateDocumentRequest.java    {id?, text, metadata?}
    │       ├── BatchCreateDocumentsRequest.java {documents: 1..100}
    │       └── SemanticSearchRequest.java    {query, topK?, similarityThreshold?, filterExpression?} + defaults
    ├── service/
    │   ├── EmbeddingService.java             text -> vector, pairwise comparison
    │   ├── DocumentIngestionService.java     store (upsert) + read back
    │   ├── SemanticSearchService.java        top-K search with threshold and metadata filter
    │   └── TextSimilarity.java               cosine similarity + keyword overlap in plain Java
    ├── repository/
    │   └── DocumentRepository.java           read one row with plain SQL (JdbcClient)
    ├── domain/                               response/result records: EmbeddingResult, SimilarityReport,
    │                                         NewDocument, StoredDocument, BatchIngestionResult, SearchHit, SearchResult
    ├── configuration/
    │   ├── EmbeddingProperties.java          lab.embedding.* (provider, model, dimensions, verify flag), validated
    │   ├── EmbeddingDimensionVerifier.java   fail-fast dimension check at startup
    │   └── EmbeddingInfoContributor.java     model + table on /actuator/info
    ├── exception/
    │   ├── ApiExceptionHandler.java          @RestControllerAdvice -> problem+json, error metric
    │   ├── InvalidRequestException.java      400 (e.g. bad filter expression, null metadata value)
    │   ├── DocumentNotFoundException.java    404
    │   ├── EmbeddingProviderException.java   503 (model failed)
    │   └── VectorStoreUnavailableException.java 503 (database failed)
    └── rag/
        ├── RagController.java                GET /api/rag/ping, POST /api/rag/embed (Lesson 0)
        └── RagService.java                   calls EmbeddingModel.embed(text)
src/main/resources/
├── application.yml                 default profile: local ONNX model, pgvector settings, actuator
├── application-openai.yml          openai profile: other model, 1536 dimensions, other table
└── db/migration/
    ├── V1__enable_pgvector.sql
    ├── V2__create_documents_minilm_l6_v2.sql
    └── V3__create_documents_openai_text_embedding_3_small.sql
src/test/java/com/aiengineeringlab/api/
├── controller/      @WebMvcTest slices (validation, status codes) with mocked services
├── service/         unit tests with mocked VectorStore / EmbeddingModel
├── configuration/   EmbeddingDimensionVerifierTest
├── integration/     PgVectorIntegrationTest, OpenAiProfileWiringTest (Testcontainers, real pgvector)
├── realmodel/       tagged "real-model": run only with -Preal-model (downloads the ONNX model)
└── support/         HashingEmbeddingModel (fake model), Testcontainers + metrics test config
```

## 4. AI ideas, step by step

### 4.1 Embedding

```text
"Employees get 12 casual leave days"  ──EmbeddingModel──>  [0.021, -0.113, 0.044, ... 384 numbers ...]
"Staff are entitled to 12 days off"   ──EmbeddingModel──>  [0.019, -0.098, 0.051, ... 384 numbers ...]   <- close
"The server runs on port 8080"        ──EmbeddingModel──>  [-0.077, 0.012, -0.130, ...]                 <- far
```

- An embedding is a fixed-length `float[]`. Texts with similar meaning get vectors that point in a similar direction.
- The **length is fixed by the model**: MiniLM always gives 384 numbers, OpenAI text-embedding-3-small 1536.
- Vectors from two different models live in different "meaning spaces" and must never be compared, even if the
  sizes matched. That is why each model has its own table (V2, V3).
- The local model **silently cuts input after 128 tokens** (about 90 English words). The 8000-character limit in
  `ApiLimits` protects the service; it does not mean the model reads all of it. Chunking (planned, section 9) fixes this.

### 4.2 Cosine similarity

```text
cosine(a, b) = (a · b) / (|a| * |b|)          a · b = a[0]*b[0] + a[1]*b[1] + ...      |a| = sqrt(a · a)

 1.0  same direction       (same meaning)
 0.0  at right angles      (unrelated)
-1.0  opposite direction

pgvector's <=> operator returns the cosine DISTANCE = 1 - cosine similarity   (lower = closer)
```

- `TextSimilarity.cosineSimilarity(a, b)` is exactly this formula in a for-loop. It throws if the sizes differ.
- Cosine ignores vector length, which matters because MiniLM's vectors are **not** unit length
  (`RealModelSemanticSimilarityTest.vectorsAreNotUnitLength`).
- `POST /api/embeddings/similarity` also prints `keywordOverlap` (shared words) so you can see that cosine finds
  "same meaning, different words" where keyword matching gives 0.

### 4.3 pgvector

- A PostgreSQL extension (`CREATE EXTENSION vector`, V1) that adds the column type `vector(n)` and distance operators:
  `<=>` cosine, `<->` Euclidean, `<#>` negative inner product.
- **HNSW index** (`... USING hnsw (embedding vector_cosine_ops)`): an approximate nearest-neighbour graph, like a
  B-tree for "closest". It must be built for the same operator the queries use (cosine here), or it is not used.
- **GIN index on `metadata`** (`jsonb_path_ops`): supports the metadata filter, which PgVectorStore turns into
  `metadata::jsonb @@ '$.department == "HR"'::jsonpath`.

### 4.4 Dimension check (three layers)

```text
Startup  1. Flyway          creates  embedding vector(384)
         2. PgVectorStore   schema-validation: true  -> checks the table matches its settings
         3. EmbeddingDimensionVerifier  embeds "dimension probe", gets N numbers
                                         N != lab.embedding.dimensions  ->  IllegalStateException, app does not start
Runtime  4. PostgreSQL itself rejects a vector of the wrong size (vector(384) column)
```

- Why measure instead of trusting config: if someone swaps the model but forgets the table, the app refuses to start
  instead of failing on the first insert or, worse, mixing two models' vectors.
- Proven by `EmbeddingDimensionVerifierTest` (start / refuse / disabled) and
  `PgVectorIntegrationTest.pgvectorRejectsAVectorOfTheWrongDimension`.

### 4.5 Ingestion (store a document)

```text
POST /api/documents {id?, text, metadata?}
  -> DocumentController.create
  -> DocumentIngestionService.ingest
       toSpringAiDocument: check metadata, pick id (client id or random UUID)
       VectorStore.add([document])
          ├─ EmbeddingModel.embed(text)          (Spring AI does this, not our code)
          └─ INSERT INTO documents_minilm_l6_v2 (id, content, metadata, embedding)
             VALUES (...) ON CONFLICT (id) DO UPDATE SET content=..., metadata=..., embedding=...
       DocumentRepository.findById(id)           (read back: vector_dims, created_at)
  <- 201 Created, Location: /api/documents/{id}
```

### 4.6 Semantic search with top-K and threshold

```text
POST /api/search {query, topK=5, similarityThreshold=0.0, filterExpression?}
  -> SemanticSearchService.search
       SearchRequest(query, topK, threshold, filter)
       VectorStore.similaritySearch(request)
          ├─ EmbeddingModel.embed(query)         same model as the documents
          └─ SELECT *, embedding <=> :q AS distance
             FROM documents_minilm_l6_v2
             WHERE embedding <=> :q < (1 - threshold)  [AND metadata::jsonb @@ '<filter>'::jsonpath]
             ORDER BY distance
             LIMIT :topK
       each row -> SearchHit(rank, id, text, metadata, score = 1 - distance, distance)
```

- **top-K** = how many nearest documents to return (`LIMIT`). Default 5, max 20.
- **threshold** = minimum cosine similarity. 0.0 means "accept all", but because the SQL is `distance < 1`, documents
  pointing *away* from the query (negative similarity) are still excluded.
- The result is "the K closest texts in meaning", **not an answer**. Turning them into an answer is the LLM's job in RAG.

### 4.7 RAG - the basic flow, and what exists on main

```mermaid
flowchart LR
    subgraph Offline[Ingestion - offline]
        D[Long document] --> CH[Chunking<br/>NOT BUILT] --> E1[Embed each chunk<br/>BUILT: VectorStore.add] --> DB[(pgvector<br/>BUILT)]
    end
    subgraph Online[Question time]
        Q[Question] --> E2[Embed question<br/>BUILT] --> RT[Retrieve top-K chunks<br/>BUILT: /api/search] --> PR[Augment: put chunks<br/>into the prompt<br/>NOT BUILT] --> LLM[Generate answer<br/>with an LLM<br/>NOT BUILT here] --> A[Answer + sources<br/>NOT BUILT]
    end
    DB --> RT
```

RAG = **R**etrieve the most relevant text, **A**ugment the prompt with it, let the LLM **G**enerate an answer grounded in that text.

| RAG term | Plain meaning | Status in this repo |
|---|---|---|
| Embedding | text -> vector | built (`EmbeddingService`, `VectorStore`) |
| Vector store | database that searches vectors by distance | built (pgvector via `PgVectorStore`) |
| Retrieval, top-K | return the K closest chunks | built (`POST /api/search`) |
| Similarity threshold | drop weak matches | built (`similarityThreshold`) |
| Metadata filter | search only inside e.g. `department == 'HR'` | built (`filterExpression`, GIN index) |
| Retrieval evaluation (hit@1, hit@3) | does the right document come first? | built (`SemanticRetrievalEvaluationTest`, `-Preal-model`) |
| Chunking + overlap | split long text into pieces under the token limit | **not built** (03-rag Lesson 1-2) |
| Prompt augmentation | "Answer using only this context: ..." | **not built** (03-rag Lesson 7) |
| Generation | LLM writes the answer | **not built here**; LLM calls exist in `ai-chat` |
| Citations / sources | answer says which chunk it used | **not built** |
| Re-ranking, hybrid (vector + keyword) search | second pass to improve ordering | **not built** |
| Guardrails, per-user access filtering | refuse off-topic, hide documents a user may not see | **not built** |

The plan for the missing parts is in [`03-rag/CURRICULUM.md`](../../03-rag/CURRICULUM.md); progress in
[`03-rag/notes/progress.md`](../../03-rag/notes/progress.md).

## 5. Database

Schema is created by Flyway at startup (`spring.flyway.enabled: true`). Spring AI does **not** create tables
(`initialize-schema: false`); it only validates them (`schema-validation: true`).

### `documents_minilm_l6_v2` (default, V2) and `documents_openai_text_embedding_3_small` (openai profile, V3)

| Column | Type | Why it exists |
|---|---|---|
| `id` | `TEXT PRIMARY KEY` | Document id. TEXT (not UUID) so readable ids like `hr-emergency-leave` work. The primary key is the **duplicate protection**: one row per id. |
| `content` | `TEXT NOT NULL` | The original text. A vector cannot be turned back into words, and results (and later RAG prompts) need the words. |
| `metadata` | `JSONB NOT NULL DEFAULT '{}'` | Filterable attributes (`department`, `documentType`, `source`, ...). |
| `embedding` | `vector(384)` / `vector(1536)` `NOT NULL` | The vector. The size is fixed by the model; a wrong-size insert fails. |
| `created_at` | `TIMESTAMPTZ NOT NULL DEFAULT now()` | Our own column. PgVectorStore never writes it, so the database fills it on first insert. An upsert does not change it. |

| Index | Why |
|---|---|
| primary key on `id` | uniqueness + fast `WHERE id = :id` (used by `GET /api/documents/{id}` and by `ON CONFLICT (id)`) |
| `..._embedding_hnsw_idx` `USING hnsw (embedding vector_cosine_ops)` | fast approximate nearest-neighbour search for `ORDER BY embedding <=> ?` |
| `..._metadata_idx` `USING gin (metadata jsonb_path_ops)` | supports the jsonpath metadata filter (`@@`) |

**Why one table per model:** vectors from different models are not comparable, so they must never share a table.
Switching models means re-embedding every document into the other table.

## 6. API walkthrough

None of the endpoints need a login (local learning service, see section 9). Errors are always
`application/problem+json`. Validation errors look like:

```json
{"title":"Invalid request","status":400,"detail":"Request validation failed",
 "errors":{"text":"text must not be blank"}}
```

(Shortened: Spring also adds standard fields such as `instance`. Numbers in the examples below are illustrative.)

### 6.1 `POST /api/embeddings` - text in, vector out (nothing stored)

| | |
|---|---|
| Who can call | anyone |
| Request | `{"text": "Employees are entitled to 12 casual leave days per year."}` |
| Response 200 | `{"text": "...", "model": "sentence-transformers/all-MiniLM-L6-v2", "dimensions": 384, "embedding": [0.021, -0.113, ...]}` |
| Errors | 400 blank / over 8000 chars / malformed JSON, 503 model failed |

**Flow:** `EmbeddingController.embed()` -> `EmbeddingService.embed()` -> `EmbeddingModel.embed(text)` (no table)

1. `@Valid EmbeddingRequest`: `text` not blank, at most `ApiLimits.MAX_TEXT_LENGTH` (8000).
2. `EmbeddingService.embed` calls `embeddingModel.embed(text)` inside `try`; any `RuntimeException` becomes `EmbeddingProviderException`.
3. Logs character count, dimensions and latency (never the text).
4. Returns `EmbeddingResult` with the **measured** vector length.

| Interview angle | Answer from the code |
|---|---|
| Duplicates / idempotency | Nothing is stored, so repeating is harmless. The same text with the same model gives the same vector. |
| Concurrency | Stateless; no shared mutable state in the service. |
| Transactions | None (no database). |
| Validation | Bean Validation on the DTO; malformed JSON -> 400 from the base handler (`EmbeddingControllerTest.malformedJsonIsABadRequest`). |
| Failure handling | Model fails (ONNX load error, OpenAI down or wrong key) -> `EmbeddingProviderException` -> **503** with a generic message; cause type logged at WARN, details at DEBUG. |
| Caching | None: the same text is embedded again each time. |
| Security | No auth. Provider error text never reaches the client. |

### 6.2 `POST /api/embeddings/similarity` - compare 2 to 10 texts

| | |
|---|---|
| Request | `{"texts": ["How many casual leaves do I get?", "What is my yearly time-off allowance?", "Reset my VPN password"]}` |
| Response 200 | `{"model": "...", "dimensions": 384, "texts": [{"label":"A","text":"..."}, ...], "pairs": [{"first":"A","second":"B","cosineSimilarity":0.71,"keywordOverlap":0.0}, ...]}` (most similar pair first) |
| Errors | 400 fewer than 2 / more than 10 texts or a blank entry, 503 model failed |

**Flow:** `EmbeddingController.similarity()` -> `EmbeddingService.compare()` -> `EmbeddingModel.embed(List)` + `TextSimilarity.cosineSimilarity / keywordOverlap`

1. `@Valid SimilarityRequest`: 2..10 non-blank texts, each at most 8000 chars.
2. **One** batched model call for all texts (`embeddingModel.embed(texts)`).
3. Labels texts A, B, C, ...
4. Double loop with `j = i + 1`: every pair once, never a text with itself.
5. Rounds to 4 decimals, sorts by cosine similarity, highest first.

| Interview angle | Answer from the code |
|---|---|
| Duplicates | Nothing stored. |
| Performance | One batched call instead of N calls (`EmbeddingServiceTest.comparesEveryPairWithOneBatchedCallMostSimilarFirst`). Pairs grow as n*(n-1)/2, which is why the list is capped at 10. |
| Failure handling | Same as 6.1: 503 on model failure. |

### 6.3 `POST /api/documents` - store one document

| | |
|---|---|
| Request | `{"id": "hr-emergency-leave", "text": "Employees can take up to 5 days of emergency leave.", "metadata": {"department": "HR", "documentType": "POLICY"}}` (`id` and `metadata` optional) |
| Response 201 | header `Location: /api/documents/hr-emergency-leave`, body `{"id": "...", "text": "...", "metadata": {...}, "embeddingDimensions": 384, "embeddingModel": "...", "createdAt": "2026-12-15T10:00:00Z"}` |
| Errors | 400 blank text / text over 8000 / id with unsafe characters or over 128 / more than 20 metadata entries / null metadata value, 503 model or database failed |

**Flow:** `DocumentController.create()` -> `DocumentIngestionService.ingest()` -> `VectorStore.add()` (embeds + `INSERT ... ON CONFLICT`) -> `DocumentIngestionService.findById()` -> `DocumentRepository.findById()` -> table `documents_minilm_l6_v2`

1. `@Valid CreateDocumentRequest`: id pattern `[A-Za-z0-9._:-]+` (max 128), text rules, metadata max 20 entries.
2. `DocumentController.toNewDocument` turns a missing `metadata` into an empty map.
3. `toSpringAiDocument`: rejects null metadata keys/values with 400, uses the client id or a random UUID.
4. `store(...)`: `vectorStore.add(...)` embeds the text and upserts the row. Errors are translated (see table). Increments metric `lab.documents.ingested`.
5. Reads the row back from PostgreSQL to return the database's `created_at` and `vector_dims(embedding)` - proof the vector really landed.
6. Controller returns 201 with a `Location` header.

| Interview angle | Answer from the code |
|---|---|
| **Duplicate requests / idempotency** | With a client `id`, sending the same request twice leaves **one row**: PgVectorStore writes `INSERT ... ON CONFLICT (id) DO UPDATE`, and the primary key guarantees uniqueness. The second call overwrites content/metadata/embedding; `created_at` keeps the first value. Proven by `PgVectorIntegrationTest.reIngestingTheSameIdUpdatesInsteadOfDuplicating`. **Without** an id, each call gets a new UUID, so a retried request creates a second row - send an id if you need safe retries. |
| **Concurrency / race conditions** | No application locks. Two requests with the same id at the same time: PostgreSQL's `ON CONFLICT DO UPDATE` locks that row, so they run one after the other and the **last writer wins**; there is never a duplicate row. Different ids do not block each other. |
| **Transactions** | No `@Transactional` in our code. One document = one upsert statement, which is atomic on its own. The read-back is a separate statement after it. The embedding call happens **before** the insert, so if the model fails nothing is written. |
| Validation | DTO annotations (400 with field errors) + `InvalidRequestException` for null metadata values (400). |
| Failure handling | `DataAccessException` from the store -> `VectorStoreUnavailableException` -> **503**. Any other exception from `vectorStore.add` comes from the embedding step -> `EmbeddingProviderException` -> **503**. DB pool exhausted (Hikari max 5, wait 5 s) also surfaces as a `DataAccessException` -> 503. |
| Caching | None. |
| Security | No auth. SQL injection: ids are bind parameters; the table name comes from config and is checked against a safe-identifier regex in `DocumentRepository`. Logs never contain the text. |

### 6.4 `POST /api/documents/batch` - store up to 100 documents

| | |
|---|---|
| Request | `{"documents": [{"id": "hr-1", "text": "...", "metadata": {...}}, {"id": "it-1", "text": "..."}]}` |
| Response 201 | `{"stored": 2, "ids": ["hr-1", "it-1"], "embeddingModel": "...", "embeddingDimensions": 384}` |
| Errors | 400 empty list / more than 100 / any invalid document (each one is validated), 503 model or database failed |

**Flow:** `DocumentController.createBatch()` -> `DocumentIngestionService.ingestAll()` -> `VectorStore.add(all)` -> table

1. `@Valid BatchCreateDocumentsRequest`: 1..100 documents, **every** document validated (`List<@Valid CreateDocumentRequest>`).
2. Converts each to `NewDocument`, then to a Spring AI `Document` (all checked **before** anything is embedded).
3. One `vectorStore.add(documents)`: Spring AI embeds the texts in batches and upserts all rows.
4. Returns count and ids (no read-back per row).

| Interview angle | Answer from the code |
|---|---|
| Duplicate requests | Same upsert as 6.3: re-sending the batch with the same ids does not create duplicates. This is what makes `02-vector-databases/scripts/load-dataset.sh` safe to run twice. |
| Concurrency | Same as 6.3 (row-level, last writer wins). |
| **Transactions / partial failure** | Not wrapped in `@Transactional`. If the embedding step fails, nothing is written. If the database fails during the write, our code does not guarantee all-or-nothing and no test covers that case. Because every write is an upsert by id, the safe recovery is: resend the whole batch. |
| Performance | One embedding call for the batch instead of one per document (`PgVectorIntegrationTest.batchIngestionEmbedsAllDocumentsInOneModelCall`). Batch size capped at 100 to bound memory and request time. |
| Failure handling | Same translation as 6.3 -> 503. |

### 6.5 `GET /api/documents/{id}?includeEmbedding=false`

| | |
|---|---|
| Request | `GET /api/documents/hr-emergency-leave?includeEmbedding=true` |
| Response 200 | the stored document (as in 6.3); with `includeEmbedding=true` also `"embedding": [ ...384 numbers... ]` |
| Errors | 404 unknown id, 503 database failed |

**Flow:** `DocumentController.get()` -> `DocumentIngestionService.findById()` -> `DocumentRepository.findById()` -> `SELECT id, content, metadata::text, vector_dims(embedding), created_at [, embedding::text] FROM documents_minilm_l6_v2 WHERE id = :id`

1. `DocumentRepository.findById` selects the vector column **only** when asked (it is large).
2. `mapRow` parses metadata JSON and, if requested, the vector text `"[0.01,-0.03,...]"` (`parseVector`).
3. Empty result -> `DocumentNotFoundException` -> 404. `DataAccessException` -> 503.

| Interview angle | Answer from the code |
|---|---|
| Idempotency | A read: safe to repeat. |
| Concurrency | Plain `SELECT`; PostgreSQL MVCC means it never blocks writers and sees the last committed version. |
| Security | `:id` is a bind parameter (no SQL injection). |
| Why plain SQL here | `VectorStore` has no "get by id" that returns the vector and `created_at`; this proves what is really in pgvector. |

### 6.6 `POST /api/search` - semantic search

| | |
|---|---|
| Request | `{"query": "How many emergency leave days can an employee take?", "topK": 5, "similarityThreshold": 0.3, "filterExpression": "department == 'HR' && documentType == 'POLICY'"}` (only `query` required) |
| Response 200 | `{"query": "...", "topK": 5, "similarityThreshold": 0.3, "filterExpression": "...", "embeddingModel": "...", "resultCount": 2, "results": [{"rank": 1, "id": "hr-emergency-leave", "text": "...", "metadata": {...}, "score": 0.83, "distance": 0.17}, ...]}` |
| Errors | 400 blank query / query over 2000 / topK outside 1..20 / threshold outside 0..1 / unparsable filter, 503 model or database failed |

**Flow:** `SearchController.search()` -> `SemanticSearchService.search()` -> `buildRequest()` -> `VectorStore.similaritySearch()` (embeds query + SQL in 4.6) -> `toHit()` per row

1. `@Valid SemanticSearchRequest`; `topKOrDefault()` = 5, `similarityThresholdOrDefault()` = 0.0.
2. `buildRequest` parses `filterExpression` with Spring AI's portable filter language; a parse error -> `InvalidRequestException` -> 400, and the store is never called.
3. `similaritySearch` embeds the query with the **same model** and runs the pgvector query.
4. `toHit` moves the raw `distance` out of metadata into its own field; `score = 1 - distance`; ranks start at 1.
5. Records the metric `lab.search.results` and logs counts, top score and latency (not the query text).

| Interview angle | Answer from the code |
|---|---|
| Idempotency | A read: repeating gives the same result while the data does not change. |
| Concurrency | Read-only; MVCC, no locks. HNSW search is approximate: in rare cases a true neighbour can be missed in exchange for speed. |
| Validation | DTO ranges + filter parsing (`SemanticSearchServiceTest.invalidFilterExpressionIsABadRequestAndNeverReachesTheStore`). |
| Failure handling | `DataAccessException` -> 503 vector store; anything else from `similaritySearch` = embedding the query failed -> 503 embedding provider. An empty result is a normal 200 with `resultCount: 0`. |
| Caching | None. |
| Security | No auth, so **no per-user filtering**: anyone can search every document. The filter text is first parsed by Spring AI into an expression tree (unparsable input -> 400); PgVectorStore then writes it into the SQL as a jsonpath string. Escaping inside that string is Spring AI's job and is not tested here. |

### 6.7 `GET /api/rag/ping` and `POST /api/rag/embed` (RAG Lesson 0, work in progress)

| | |
|---|---|
| `GET /api/rag/ping` | returns a fixed text from `RagService.ping()` (a note on why constructor injection is used) |
| `POST /api/rag/embed` | body = raw text (send `Content-Type: text/plain`), response = JSON array of floats, e.g. `[0.021, -0.113, ...]` |

**Flow:** `RagController.ping()` -> `RagService.ping()`; `RagController.embbed()` -> `RagService.embed()` -> `EmbeddingModel.embed(text)` (no table)

- This is the starting point of the hand-built RAG track ([`03-rag`](../../03-rag/)); later lessons add chunking,
  storage, retrieval and generation here.
- Current state, as on `main`: no DTO and no Bean Validation (any non-empty body is embedded), the model call is not
  wrapped, so a model failure falls through to the generic handler as **500** (not 503). The method name is `embbed`
  and the `ragService` field is `public`. No test covers these two endpoints yet.

### 6.8 Actuator

`GET /actuator/health` (database + disk), `GET /actuator/info` (model, dimensions, table, distance and index type from
`EmbeddingInfoContributor`, no secrets), `GET /actuator/metrics` (`lab.documents.ingested`, `lab.search.results`,
`lab.api.errors` by `type`). Checked by `PgVectorIntegrationTest.healthAndInfoExposeDatabaseAndModelWithoutSecrets`.

## 7. Cross-cutting

| Topic | How it works here |
|---|---|
| Security | **None**: no authentication, no roles, no per-user document filtering. Local learning service only. `show-details: always` on health is a local convenience. |
| Error handling | `ApiExceptionHandler` (problem+json): validation 400 with `errors` per field, `InvalidRequestException` 400, `DocumentNotFoundException` 404, `EmbeddingProviderException` / `VectorStoreUnavailableException` 503 with generic text, anything else 500. Each is counted in `lab.api.errors{type}`. `server.error.include-message/stacktrace: never`. |
| Why the services translate exceptions | So the client learns *which* dependency failed (model vs database) without seeing provider messages, which can contain request details or masked keys. |
| Caching | None. |
| Rate limiting / retries / timeouts | None of our own. Hikari pool: max 5 connections, 5 s connection timeout. |
| Logging | Counts, sizes, latencies, scores - never document text or queries (they can contain personal data). Spring AI's `log-query-response: false`. |
| Config | `application.yml` (local model) and `application-openai.yml`. Values from env vars or the repo's `.env` (`spring.config.import`); real env vars win. `EmbeddingProperties` is validated at startup (`@NotBlank`, `@Positive`). |

## 8. How to run and how to test

### Run

From the repository root:

```bash
cp .env.example .env                  # once; set POSTGRES_PASSWORD
docker compose up -d                  # PostgreSQL + pgvector on port 5433
cd services/ai-engineering-api
./mvnw spring-boot:run                # Windows: mvnw.cmd spring-boot:run
```

The first start downloads the embedding model (~90 MB) into `~/.cache/ai-engineering-lab/onnx`; DJL also downloads
PyTorch native libraries into `~/.djl.ai` on the first embedding. Startup log lines worth reading:

```text
Successfully applied 3 migrations ...                       # Flyway created the vector tables
PG VectorStore schema validation successful                 # Spring AI agrees with the schema
Embedding model verified: ... dimensions=384 ...            # the model really returns 384 numbers
Tomcat started on port 8080
```

```bash
curl -s -X POST localhost:8080/api/embeddings -H 'Content-Type: application/json' \
  -d '{"text": "Employees are entitled to 12 casual leave days per year."}'

curl -s -X POST localhost:8080/api/documents -H 'Content-Type: application/json' \
  -d '{"id": "hr-emergency-leave", "text": "Employees can take up to 5 days of emergency leave.",
       "metadata": {"department": "HR", "documentType": "POLICY"}}'

curl -s -X POST localhost:8080/api/search -H 'Content-Type: application/json' \
  -d '{"query": "How many emergency leave days can an employee take?", "topK": 5}'

curl -s -X POST localhost:8080/api/search -H 'Content-Type: application/json' \
  -d '{"query": "leave", "topK": 5, "filterExpression": "department == '\''HR'\'' && documentType == '\''POLICY'\''"}'

curl -s -X POST localhost:8080/api/rag/embed -H 'Content-Type: text/plain' -d 'hello world'
```

More requests: [`requests.http`](requests.http) and the [Postman collection](../../postman/ai-engineering-lab.postman_collection.json).

**OpenAI instead of the local model:** in `.env` set `EMBEDDING_PROVIDER=openai` and `OPENAI_API_KEY=...` (never
commit it). This switches the `EmbeddingModel` bean, the dimension (1536) and the table. Documents stored with the
local model are not visible in the OpenAI table; load them again (which re-embeds them).

| Variable | Default | Meaning |
|---|---|---|
| `EMBEDDING_PROVIDER` | `local` | `local` (ONNX MiniLM) or `openai` |
| `OPENAI_API_KEY` | (none) | only for `openai` |
| `EMBEDDING_MODEL_CACHE_DIR` | `~/.cache/ai-engineering-lab/onnx` | ONNX model cache |
| `POSTGRES_HOST` / `POSTGRES_PORT` / `POSTGRES_DB` | `localhost` / `5433` / `ai_lab` | database location |
| `POSTGRES_USER` / `POSTGRES_PASSWORD` | `ai_lab` / (none) | credentials (the password has no default) |
| `SERVER_PORT` | `8080` | HTTP port |

### Test

```bash
./mvnw verify              # 53 tests: unit + @WebMvcTest + Testcontainers pgvector (needs Docker), fake model, no key
./mvnw test -Preal-model   # 4 tests with the REAL model (downloads ~90 MB)
```

No test calls a paid API. Integration tests use `HashingEmbeddingModel` (a deterministic keyword-hashing fake:
fine for storage/ordering/filters, useless for meaning) or a local OpenAI-compatible stub. They are skipped
when Docker is not available.

| Claim | Test that proves it |
|---|---|
| Flyway created `vector(384)` | `PgVectorIntegrationTest.flywayCreatedTheVectorTableWithTheModelsDimension` |
| Text, metadata, vector and `created_at` are stored | `PgVectorIntegrationTest.ingestedDocumentIsStoredWithTextMetadataVectorAndTimestamp` |
| Same id twice = one row (idempotent upsert) | `PgVectorIntegrationTest.reIngestingTheSameIdUpdatesInsteadOfDuplicating` |
| Batch = one embedding call | `PgVectorIntegrationTest.batchIngestionEmbedsAllDocumentsInOneModelCall`, `DocumentIngestionServiceTest.storesABatchWithOneVectorStoreCall` |
| Nearest first, top-K respected | `PgVectorIntegrationTest.searchReturnsNearestDocumentsFirstAndRespectsTopK` |
| Metadata filter narrows results | `PgVectorIntegrationTest.metadataFilterRestrictsTheCandidates` |
| Wrong-size vector rejected by the DB | `PgVectorIntegrationTest.pgvectorRejectsAVectorOfTheWrongDimension` |
| App refuses to start on a dimension mismatch | `EmbeddingDimensionVerifierTest.refusesToStartWhenTheModelProducesADifferentSize` |
| Model failure -> 503, DB failure -> 503 | `DocumentIngestionServiceTest.translatesEmbeddingFailures / translatesDatabaseFailures`, `SemanticSearchServiceTest.translatesEmbeddingFailures / translatesDatabaseFailures`, `EmbeddingServiceTest.wrapsProviderFailures` |
| Bad filter -> 400, store never called | `SemanticSearchServiceTest.invalidFilterExpressionIsABadRequestAndNeverReachesTheStore` |
| Unknown id -> 404 | `DocumentIngestionServiceTest.unknownIdIsNotFound` |
| Validation rules (blank, sizes, ranges, unsafe ids, batch) | `EmbeddingControllerTest`, `DocumentControllerTest`, `SearchControllerTest` |
| Cosine maths (1, 0, -1, size mismatch, zero vector) | `TextSimilarityTest` |
| `openai` profile picks the OpenAI model, its table, 1536 dims, batching | `OpenAiProfileWiringTest` (local stub server, not real OpenAI) |
| Real model: same meaning scores far higher; 128-token truncation; vectors not unit length | `RealModelSemanticSimilarityTest` (`-Preal-model`) |
| Real model: hit@3 >= 85%, hit@1 >= 70%, beats keyword matching on paraphrases | `SemanticRetrievalEvaluationTest` (`-Preal-model`) |
| Health and info show DB and model, no secrets | `PgVectorIntegrationTest.healthAndInfoExposeDatabaseAndModelWithoutSecrets` |

## 9. Not implemented / known limits

- **No LLM and no full RAG flow** in this service: no chunking, no prompt augmentation, no generation, no citations,
  no re-ranking or hybrid search (section 4.7). `rag/` only has Lesson 0.
- **`/api/rag/embed` is unvalidated and untested**, and a model failure there returns 500 instead of 503 (section 6.7).
- **The local model silently truncates at 128 tokens.** Long documents lose their tail until chunking exists.
- **No authentication, no per-user access control** on documents or search.
- **No explicit transactions**: a batch is not guaranteed all-or-nothing on a database failure; resend it (upserts make that safe).
- **POST without an `id` is not idempotent**: a retried request creates a second document.
- **No caching, retries, timeouts or rate limits** of our own.
- **OpenAI verified only against a local stub**, never against OpenAI's real servers.
- **Small model quality:** in the evaluation, 2 of 16 queries put the right document at rank 2, not rank 1.
- **Heavy native runtime:** the jar is ~280 MB (ONNX Runtime and tokenizer natives for all OSes).

Interview Q&A: [embeddings](../../docs/interview/embeddings.md), [vector databases](../../docs/interview/vector-databases.md).
Troubleshooting: see the table below.

| Symptom | Fix |
|---|---|
| `Connection refused` on 5433 | `docker compose up -d` and wait for `healthy`; check `POSTGRES_PORT` |
| `password authentication failed` | `.env` password differs from the one the volume was created with -> `docker compose down -v` (deletes data) |
| `Embedding model ... produced N dimensions but the service is configured for M` | model and table do not match; check `EMBEDDING_PROVIDER` and `lab.embedding.dimensions` |
| first start hangs at "Caching the URL ..." | the model is downloading (~90 MB) |
| `EngineException` / download error from `ai.djl` on first embedding | DJL could not download PyTorch natives from `publish.djl.ai`; allow that host, or add the `ai.djl.pytorch:pytorch-native-cpu` and `pytorch-jni` jars for your OS |
| Tests skipped | Docker is not running (integration tests are skipped without Docker) |

# AI Engineering Lab

A hands-on lab for becoming an **AI Application / AI Backend Engineer** on a Java + Spring Boot foundation.
The focus is *using* existing AI models from well-engineered backends: embeddings, vector databases, RAG, tool calling,
agents, MCP, memory, security, observability. No model training and no ML research.

[![CI](https://github.com/ARGOD2213/ai-engineering-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/ARGOD2213/ai-engineering-lab/actions/workflows/ci.yml)

## Lab map

Two runnable Spring Boot services, plus one folder per topic with notes, experiments and measured results.

| Where | What it teaches | Runs as | Status |
|---|---|---|---|
| [`01-embeddings/`](01-embeddings/) | What an embedding is, model choice, cost/latency, the 128-token truncation limit | notes + `run.sh` experiments against `ai-engineering-api` | done |
| [`02-vector-databases/`](02-vector-databases/) | What a vector DB does; pgvector setup, the SQL Spring AI generates, retrieval quality on a 30-document dataset | `load-dataset.sh`, `search.sh` against `ai-engineering-api` | pgvector done; Chroma/Qdrant/Redis planned |
| [`03-rag/`](03-rag/) | RAG built by hand first (chunking, tokens, retrieval, generation), then ported to Spring AI | lessons in [`CURRICULUM.md`](03-rag/CURRICULUM.md); code grows in `ai-engineering-api/.../rag` | Lesson 0 done |
| [`04-ai-agents/`](04-ai-agents/) | Tool calling and agent loops | | planned |
| [`05-mcp/`](05-mcp/) | Model Context Protocol servers and clients | | planned |
| [`services/ai-engineering-api/`](services/ai-engineering-api/) | Embeddings → pgvector → semantic search, no LLM (Java 21, Spring Boot 4.1, Spring AI 2.0); `rag/` package holds RAG Lesson 0 | `:8080`, needs Docker (pgvector) | done, 53 tests |
| [`services/ai-chat/`](services/ai-chat/) | Chat with an LLM (Gemini): `ChatClient` (`/chat`), system prompt + template (`/explain`), structured output into a record (`/leave`), chat memory in PostgreSQL (`/memory-chat`), tool calling (`/tool-chat`, `/loan-chat`) (Java 25, Spring Boot 4.2, Spring AI 2.1) | `:8080`, needs a Gemini key in a git-ignored file and Docker (PostgreSQL) for `/memory-chat` | Days 2-5, 8 and 9 built, 33 tests |

```mermaid
flowchart LR
    subgraph api[ai-engineering-api: no LLM]
        A1[REST] --> A2[EmbeddingModel<br/>all-MiniLM-L6-v2] --> A3[VectorStore] --> A4[(PostgreSQL + pgvector)]
    end
    subgraph chat[ai-chat: LLM]
        C1[REST] --> C2[ChatClient<br/>prompts + .entity] --> C3[Gemini]
    end
    api -. "milestone 3 joins them: retrieve, then generate (RAG)" .-> chat
```

## API map: every endpoint, where its code lives

Each service has a **KT document** (its README) that walks through every endpoint step by step:
controller -> service -> repository / table, then duplicates, concurrency, transactions, validation and failure handling.

| Service | Endpoint | Controller -> service -> storage | KT section |
|---|---|---|---|
| ai-engineering-api | `POST /api/embeddings` | `EmbeddingController.embed` -> `EmbeddingService.embed` -> `EmbeddingModel` (nothing stored) | [6.1](services/ai-engineering-api/README.md#61-post-apiembeddings---text-in-vector-out-nothing-stored) |
| ai-engineering-api | `POST /api/embeddings/similarity` | `EmbeddingController.similarity` -> `EmbeddingService.compare` -> `EmbeddingModel` + `TextSimilarity` | [6.2](services/ai-engineering-api/README.md#62-post-apiembeddingssimilarity---compare-2-to-10-texts) |
| ai-engineering-api | `POST /api/documents` | `DocumentController.create` -> `DocumentIngestionService.ingest` -> `VectorStore.add` (upsert) + `DocumentRepository.findById` -> `documents_minilm_l6_v2` | [6.3](services/ai-engineering-api/README.md#63-post-apidocuments---store-one-document) |
| ai-engineering-api | `POST /api/documents/batch` | `DocumentController.createBatch` -> `DocumentIngestionService.ingestAll` -> `VectorStore.add` | [6.4](services/ai-engineering-api/README.md#64-post-apidocumentsbatch---store-up-to-100-documents) |
| ai-engineering-api | `GET /api/documents/{id}` | `DocumentController.get` -> `DocumentIngestionService.findById` -> `DocumentRepository.findById` (plain SQL) | [6.5](services/ai-engineering-api/README.md#65-get-apidocumentsidincludeembeddingfalse) |
| ai-engineering-api | `POST /api/search` | `SearchController.search` -> `SemanticSearchService.search` -> `VectorStore.similaritySearch` (pgvector `<=>`) | [6.6](services/ai-engineering-api/README.md#66-post-apisearch---semantic-search) |
| ai-engineering-api | `GET /api/rag/ping`, `POST /api/rag/embed` | `RagController` -> `RagService` -> `EmbeddingModel` (RAG Lesson 0, work in progress) | [6.7](services/ai-engineering-api/README.md#67-get-apiragping-and-post-apiragembed-rag-lesson-0-work-in-progress) |
| ai-chat | `GET /chat` | `ChatController.chat` -> `ChatClient` -> Gemini | [6.1](services/ai-chat/README.md#61-get-chatq) |
| ai-chat | `GET /explain` | `PromptController.explain` -> `ChatClient` (system prompt + template) -> Gemini | [6.2](services/ai-chat/README.md#62-get-explaintopiclevel) |
| ai-chat | `GET /leave` | `LeaveController.parse` -> `ChatClient` `.entity(LeaveRequest.class)` -> Gemini | [6.3](services/ai-chat/README.md#63-get-leavetext) |
| ai-chat | `GET /memory-chat` | `MemoryChatController.chat` -> `ChatClient` + `MessageChatMemoryAdvisor` (history in PostgreSQL) -> Gemini | [6.4](services/ai-chat/README.md#64-get-memory-chatconversationidq) |
| ai-chat | `GET /tool-chat` | `ToolChatController.chat` -> `ChatClient` `.tools(ServerTools)` -> Gemini asks, Spring AI runs the `@Tool` method | [6.5](services/ai-chat/README.md#65-get-tool-chatq) |
| ai-chat | `GET /loan-chat` | `LoanChatController.chat` -> `ChatClient` + `LoanTools.getLoanStatus` -> `LoanRepository` (H2) | [6.6](services/ai-chat/README.md#66-get-loan-chatq) |

Concepts explained step by step in the KT documents:

- ai-engineering-api: [embeddings, cosine similarity, pgvector, the dimension check, ingestion, semantic search with top-K and threshold, and the RAG flow with what is built and what is not](services/ai-engineering-api/README.md#4-ai-ideas-step-by-step).
- ai-chat: [ChatClient, system prompt, prompt templates and `.param`, structured output with `.entity`, chat memory with an advisor and PostgreSQL, tool calling with inputs and failures, 400/502 error handling, and testing with a stand-in model](services/ai-chat/README.md#5-spring-ai-ideas-step-by-step).

## Roadmap

| # | Milestone | Status |
|---|-----------|--------|
| 1 | Embeddings → pgvector → semantic search (no LLM) | **done** |
| 1b | Chat basics with an LLM: ChatClient, system prompts, templates, structured output, chat memory, tool calling (`services/ai-chat`) | **done** (Days 2-5, 8, 9) |
| 2 | Same dataset and experiment on Chroma, Qdrant, Redis: "what changes when the vector DB changes?" | planned |
| 3 | RAG: chunking, retrieval tuning, LLM answer generation with sources | in progress (Lesson 0 done) |
| 4 | Tool calling and agents | planned |
| 5 | MCP | planned |

## Quick start

Prerequisites: **Java 21** (the `ai-chat` service needs **Java 25**), **Docker** (with Compose v2), **Git**. Maven is not required (wrapper included). No API key is needed for `ai-engineering-api`; `ai-chat` needs a Gemini key.

```bash
git clone https://github.com/ARGOD2213/ai-engineering-lab.git
cd ai-engineering-lab

# 1. Configuration (git-ignored). Set POSTGRES_PASSWORD to any value.
cp .env.example .env

# 2. PostgreSQL + pgvector
docker compose up -d
docker compose ps                                     # wait for "(healthy)"
./infrastructure/docker/postgres/verify-pgvector.sh   # prints "pgvector OK"

# 3. The service (first start downloads the ~90 MB embedding model)
cd services/ai-engineering-api
./mvnw spring-boot:run                                # Windows: mvnw.cmd spring-boot:run
```

In a second terminal, from the repository root:

```bash
# Text → vector
curl -s -X POST localhost:8080/api/embeddings -H 'Content-Type: application/json' \
  -d '{"text": "Employees are entitled to 12 casual leave days per year."}'

# Same meaning vs. different meaning
./01-embeddings/experiments/semantic-similarity/run.sh

# Load 30 sample documents, then search by meaning
./02-vector-databases/scripts/load-dataset.sh
./02-vector-databases/scripts/search.sh "How much time off do I get when a close relative suddenly passes away?" 3
```

Windows without bash: use the Postman collection in [`postman/`](postman/) or
[`requests.http`](services/ai-engineering-api/requests.http) in IntelliJ.

Stop everything: `Ctrl+C` for the service, then `docker compose down` (add `-v` to delete the data).

### The chat service (needs a Gemini key)

```bash
cd services/ai-chat
cp src/main/resources/application-local.properties.example src/main/resources/application-local.properties
# put your key in application-local.properties (git-ignored), then:
./mvnw spring-boot:run
curl -s "localhost:8080/explain?topic=embeddings&level=beginner"
```

Both services use port 8080: run one at a time, or start one with `--server.port=8081`
(`./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8081`). Details: [ai-chat README](services/ai-chat/README.md).

## Tests

No test needs an API key or calls a paid model. Each service is tested on its own:

```bash
cd services/ai-engineering-api
./mvnw verify              # 53 tests; integration tests start a throwaway pgvector container (needs Docker)
./mvnw test -Preal-model   # 4 extra tests against the real ONNX model, incl. the retrieval evaluation (downloads ~90 MB)

cd services/ai-chat
./mvnw verify              # 33 tests; Gemini is replaced by a stand-in ChatModel; chat memory tests start a throwaway PostgreSQL (needs Docker)
```

| Module | Stand-in used in tests | Kinds of tests |
|---|---|---|
| ai-engineering-api | `HashingEmbeddingModel` (deterministic, 384-d) | unit (services, similarity math, dimension check), `@WebMvcTest` controller slices (validation, error mapping), Testcontainers pgvector integration (Flyway schema, store, search), OpenAI wire-format test against a local stub server |
| ai-chat | stand-in `ChatModel` that records the prompt | controller unit tests (exact prompt sent, JSON mapped to record), `@WebMvcTest` over all endpoints (400 before any model call, 502 on model failure) |

Tests tagged `real-model` are excluded by default (Maven profile `default-tests`), so the normal build stays offline-friendly.

**CI:** [`.github/workflows/ci.yml`](.github/workflows/ci.yml) runs `./mvnw -B verify` for both modules on every push and pull
request (Java 21 for `ai-engineering-api`, Java 25 for `ai-chat`). It uses no secrets.

## Repository structure

```text
ai-engineering-lab/
├── README.md                    you are here
├── .env.example                 all environment variables (copy to .env, which is git-ignored)
├── .github/workflows/ci.yml     build + tests for every service, no secrets
├── docker-compose.yml           PostgreSQL + pgvector (only service started in milestone 1)
├── 01-embeddings/               what/why of embeddings, model choice, cost, latency, limits
│   ├── notes/                   short "why" answers tied to the code
│   └── experiments/             same-vs-different meaning, token-limit truncation (with measured results)
├── 02-vector-databases/         what a vector DB does, and what changes when it changes
│   ├── dataset/                 30 documents + 16 evaluation queries (DB-independent)
│   ├── scripts/                 load-dataset.sh, search.sh
│   ├── pgvector/                milestone 1: setup, SQL, measured results, gotchas
│   └── chroma/ qdrant/ redis/   milestone 2 (planned)
├── 03-rag/                      RAG curriculum, lesson notes, sample story (lessons in progress)
├── 04-ai-agents/ 05-mcp/        future milestones (intentionally empty)
├── docs/
│   ├── architecture/            overview, embedding flow, search flow, security, observability
│   ├── decisions/               ADR-001 pgvector, ADR-002 embedding model, ADR-003 repo structure
│   ├── interview/               embeddings, vector databases, chat and prompts
│   └── weekly-notes/            your learning log
├── infrastructure/docker/       files mounted by Compose (init + verification SQL)
├── postman/                     API collection
└── services/
    ├── ai-engineering-api/      Spring Boot service: embeddings + pgvector search (modular monolith)
    └── ai-chat/                 Spring Boot service: ChatClient, prompts, structured output (Gemini)
```

The structure follows the original plan with two deliberate changes, explained in [ADR-003](docs/decisions/ADR-003-repository-structure.md):
`docker-compose.yml` lives at the root (one `.env` for Compose and the app; commands work without `-f`), and
`02-vector-databases/` has a shared `dataset/` so every store runs the same experiment.

## Where to start reading

0. The two KT documents: [ai-engineering-api](services/ai-engineering-api/README.md) and [ai-chat](services/ai-chat/README.md)
1. [01-embeddings/README.md](01-embeddings/README.md), then the [experiment](01-embeddings/experiments/semantic-similarity/README.md)
2. [docs/architecture/overview.md](docs/architecture/overview.md): who does what (Spring Boot / Spring AI / EmbeddingModel / VectorStore / pgvector)
3. [02-vector-databases/pgvector/README.md](02-vector-databases/pgvector/README.md): the SQL Spring AI generates, plus measured retrieval results
4. [01-embeddings/notes/developer-notes.md](01-embeddings/notes/developer-notes.md): the "why" questions
5. [docs/interview/](docs/interview/): practise explaining it
6. [services/ai-chat/README.md](services/ai-chat/README.md): the LLM side (prompts, templates, structured output)

## Known limitations

Full, per-service lists are in the "Not implemented / known limits" section of each KT document
([ai-engineering-api](services/ai-engineering-api/README.md#9-not-implemented--known-limits),
[ai-chat](services/ai-chat/README.md#9-not-implemented--known-limits)). The most important ones:

### ai-engineering-api (milestone 1)

- **OpenAI verified only against a stub.** The `openai` profile is tested end-to-end against a local server that speaks the
  OpenAI embeddings wire format (`OpenAiProfileWiringTest`): model selection, API key header, 1536-d vectors, own table, batching.
  It was **not** run against OpenAI's real servers: the build environment could not reach `api.openai.com` and had no key.
  Verify it once with your own key.
- **The local model truncates input at 128 tokens** (silently). Documents must stay short until chunking arrives in milestone 3.
- **Small model quality:** 2 of 16 evaluation queries put the right document at rank 2, not rank 1.
- **Heavy native runtime:** the jar is ~280 MB (ONNX Runtime and tokenizer natives for all OSes); the first embedding
  makes DJL download PyTorch native libraries from `publish.djl.ai` (corporate proxies may block it; see the service README).
- **No authentication.** This is a local learning service. See [security](docs/architecture/security.md).
- **Similarity threshold 0** still hides documents with negative similarity (Spring AI PgVectorStore behaviour).
- **RAG is not built end to end yet**: retrieval exists (`/api/search`); chunking, prompt augmentation and generation do not.

### ai-chat

- **Gemini is only exercised manually.** Tests and CI use a stand-in `ChatModel`; a real call needs your own key.
- **No retry, timeout or rate-limit policy is configured in this service** (library defaults apply): a failed call becomes a 502.
- **No authentication**, like the rest of the lab: do not expose it publicly, since every request spends tokens on your key.

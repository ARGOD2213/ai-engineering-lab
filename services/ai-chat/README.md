# ai-chat (KT document)

## 1. What this service does

A small Spring Boot service for learning the **chat** side of Spring AI. It sends text to an LLM (Google Gemini)
and returns the answer, in six steps of growing difficulty:

- `GET /chat` - send one question, get the answer as plain text.
- `GET /explain` - the same, but with a **system prompt** (fixed rules) and a **prompt template** (a text with `{holes}`).
- `GET /leave` - **structured output**: free text in, a typed Java object (`LeaveRequest`) out, as JSON.
- `GET /memory-chat` - **chat memory**: the model remembers earlier messages of the same conversation
  (`conversationId`). The history is stored in PostgreSQL.
- `GET /tool-chat` - **tool calling**: the model asks our Java methods for facts it cannot know (server time, weather).
- `GET /loan-chat` - **a tool with an input that can fail**: the model looks up a fake loan in an H2 table and gets a
  clean "not found" or "bad id" answer instead of guessing.

Only `/memory-chat` keeps state: the chat history, in one PostgreSQL table (section 4). The other three endpoints
are stateless. The service is separate from `ai-engineering-api` on purpose: that service has embeddings and search
but no LLM. Both use the same PostgreSQL from the repo's `docker-compose.yml`.

| | |
|---|---|
| Java | 25 |
| Spring Boot | 4.2.0 (`spring-boot-starter-web`) |
| Spring AI | 2.1.0 (`ChatClient`, prompt templates, structured output) |
| Model | Google Gemini via `spring-ai-starter-model-google-genai` |
| Database | PostgreSQL (same `ai_lab` database as `ai-engineering-api`), only for chat memory |
| Tests | JUnit 5, AssertJ, MockMvc (`@WebMvcTest`), `@SpringBootTest`, Testcontainers (PostgreSQL); a stand-in model, no key needed |

## 2. Architecture

```mermaid
flowchart LR
    Client[Browser / curl] -->|GET /chat, /explain, /leave| C[Controller]
    C -->|1. check input| U[UserInput]
    U -.->|blank or too long| H[AiCallErrorHandler<br/>400 / 502 as problem+json]
    C -->|2. build prompt + call| CC[ChatClient]
    P[(prompts/*.st<br/>on the classpath)] -.->|system prompt, template| C
    CC --> M[ChatModel<br/>Gemini starter]
    M -->|HTTPS| G[Google Gemini API]
    CC -.->|model failed or bad JSON| H
```

| Component | What it does |
|---|---|
| **Controllers** (`ChatController`, `PromptController`, `LeaveController`) | One per lesson. Each one checks the input, builds the prompt with `ChatClient`, and returns the answer. |
| **`UserInput`** | One small helper used by all three controllers. Rejects blank text and text longer than 2000 characters with 400, *before* the model is called. |
| **`ChatClient`** | Spring AI's fluent API: `.prompt().system(...).user(...).call().content()`. It builds the list of messages, calls the model and converts the answer. |
| **`ChatModel`** | The low-level connection to one provider. The Gemini starter creates it from your key. Tests replace it with a stand-in. |
| **Prompt files** (`src/main/resources/prompts/*.st`) | The prompt wording lives in text files, not in Java strings - like SQL kept out of Java code. |
| **`AiCallErrorHandler`** | Turns exceptions into RFC 9457 problem responses: 400 for bad input, 502 when the model call fails. |

**Why there is no service layer here.** Each endpoint is "check input, call the model, return". A service class would
only pass the same call through, so the controllers use `ChatClient` directly. When an endpoint gets real logic
(retries, saving history, combining with search) that logic should move into a service class.

## 3. Project structure

```text
services/ai-chat/
├── pom.xml                                   Spring Boot 4.2 + Spring AI 2.1 BOM + Gemini starter
├── src/main/java/com/aiengineeringlab/chat/
│   ├── AiChatApplication.java                main class (@SpringBootApplication)
│   ├── ChatController.java                   Day 2: GET /chat     - plain call, .content()
│   ├── PromptController.java                 Day 3: GET /explain  - defaultSystem + template + .param
│   ├── LeaveController.java                  Day 4: GET /leave    - .entity(LeaveRequest.class)
│   ├── LeaveRequest.java                     the record the model's JSON is turned into (+ LeaveType enum)
│   ├── MemoryChatController.java             Day 5: GET /memory-chat - MessageChatMemoryAdvisor + conversationId
│   ├── ChatMemoryConfig.java                 Day 5: ChatMemory bean = last 20 messages, stored in PostgreSQL
│   ├── ToolChatController.java               Day 8: GET /tool-chat - .tools(new ServerTools())
│   ├── ServerTools.java                      Day 8: @Tool getServerTime(), getWeather(city)
│   ├── LoanChatController.java               Day 9: GET /loan-chat - defaultSystem + defaultTools(loanTools)
│   ├── LoanTools.java                        Day 9: @Tool getLoanStatus(loanId): found / NOT_FOUND / throws on bad id
│   ├── LoanRepository.java                   Day 9: private in-memory H2 with fake loans (JdbcTemplate, ? parameters)
│   ├── Loan.java                             Day 9: record for one loan row
│   ├── UserInput.java                        input check shared by all endpoints (400 if blank / > 2000 chars)
│   └── AiCallErrorHandler.java               @RestControllerAdvice: 400 / 502 as problem+json
├── src/main/resources/
│   ├── application.properties                profile `local`, PostgreSQL connection (read from the repo's .env), chat memory table
│   ├── application-local.properties.example  copy to application-local.properties and put your key in it
│   └── prompts/
│       ├── tutor-system.st                   system prompt for /explain (who the model is, how to answer)
│       ├── explain.st                        user template for /explain, holes {topic} and {level}
│       ├── leave-system.st                   system prompt for /leave, hole {today}
│       └── loan-system.st                    system prompt for /loan-chat (use the tool, never invent loan data)
│   └── loans/schema.sql, loans/data.sql      Day 9: the fake loan table and its 3 rows (H2 only)
└── src/test/java/com/aiengineeringlab/chat/  9 test classes + Postgres Testcontainers config + tool stand-in model, all with a stand-in model (see section 8)
```

## 4. Database

One table, used only by `/memory-chat`. It is created by Spring AI's JDBC chat memory starter at startup
(`spring.ai.chat.memory.repository.jdbc.initialize-schema=always` runs its `schema-postgresql.sql`, which uses
`CREATE TABLE IF NOT EXISTS`, so restarts are safe):

```sql
SPRING_AI_CHAT_MEMORY (
    conversation_id VARCHAR(36) NOT NULL,   -- the id the client sends, like a JSESSIONID
    content         TEXT        NOT NULL,   -- the message text
    type            VARCHAR(10) NOT NULL,   -- USER, ASSISTANT, SYSTEM or TOOL
    "timestamp"     TIMESTAMP   NOT NULL,
    sequence_id     BIGINT      NOT NULL    -- order of messages inside one conversation
)
-- indexes on (conversation_id, "timestamp") and (conversation_id, sequence_id)
```

- **Why not Flyway?** `ai-engineering-api` already runs Flyway (V1 to V4) on the same `public` schema. A second
  Flyway in this service would fight over the same `flyway_schema_history` table. The starter's own
  `IF NOT EXISTS` script is enough for one table.
- **One row per message**, so one question + one answer = 2 rows. Only the last 20 per conversation are kept
  (section 5.7).
- **Transactions:** saving a conversation deletes its old rows and inserts the current window inside one
  transaction (Spring AI's `JdbcChatMemoryRepository`), so a reader never sees half a history.
- `/loan-chat` uses its own small **H2** database in RAM (`loans/schema.sql`, 3 fake rows), created inside
  `LoanRepository`. It is not a Spring `DataSource` bean on purpose: a second `DataSource` bean would stop Spring Boot
  from configuring the PostgreSQL one. It is gone on restart, which is fine for practice data.
- The other endpoints touch no table.

## 5. Spring AI ideas, step by step

### 5.1 ChatClient - how one call travels

```text
Your code                          Spring AI                           Gemini
---------                          ---------                           ------
chatClient.prompt()           -->  new, empty request
  .user("What is an embedding?")   adds a USER message
  .call()                     -->  builds Prompt [USER: ...]  ----->  HTTPS request
                                                               <-----  reply text
  .content()                  -->  returns the reply as a String
```

- `ChatClient.Builder` is created by Spring AI's auto-configuration. Each controller gets **its own fresh builder**
  (prototype scope), so a setting made by one controller (like a system prompt) never leaks into another.
- Each controller calls `builder.build()` once, in its constructor. The `ChatClient` is then shared by all request
  threads; each `.prompt()` starts a separate request, so two users never see each other's messages.

### 5.2 System prompt with `defaultSystem` (`PromptController`)

```text
Constructor (runs once):   builder.defaultSystem(tutor-system.st).build()
                                      |
Every call to /explain:   [SYSTEM: "You are a patient tutor ..."]   <- added automatically
                          [USER:   "Explain embeddings to a beginner Java developer ..."]
```

- **System message** = the fixed rules: who the model is, how long to answer, "say so if unsure".
- **User message** = the per-request input.
- Keeping the rules in the system message keeps your instructions apart from what the user typed.
- `defaultSystem` sets it once for every call of *that* client. `/chat` has no system message - proven by
  `ChatApiWebTest.chatHasNoSystemPromptEvenThoughPromptControllerSetsOne`.

### 5.3 Prompt templates and `.param` (`PromptController`, `LeaveController`)

```text
explain.st (file):     "Explain {topic} to a {level} Java developer. ..."
                                 |                |
.param("topic", "embeddings")  --+                |
.param("level", "beginner")    -------------------+
                                 v
sent to the model:     "Explain embeddings to a beginner Java developer. ..."
```

- A template is a text with `{placeholders}`. `.param(name, value)` fills one placeholder.
- `/leave` uses the same idea in the **system** message: `leave-system.st` contains `{today}`, filled with
  `LocalDate.now()`. The model does not know today's date, so otherwise it could not turn "tomorrow" into a real date.
- `PromptControllerTest` checks that no `{topic}` is left in what is sent; `LeaveControllerTest` does the same for `{today}`.

### 5.4 Structured output with `.entity(LeaveRequest.class)` (`LeaveController`)

```text
1. You write a record:   record LeaveRequest(String employeeName, LeaveType leaveType,
                                             LocalDate fromDate, LocalDate toDate, int days, String reason)

2. Before the call, Spring AI reads the record and APPENDS to the user message:
     "Your response should be in JSON format.
      Do not include any explanations, only provide a RFC8259 compliant JSON response ...
      Here is the JSON Schema instance your output must adhere to: { ...schema of LeaveRequest... }"

3. Gemini replies:       {"employeeName":"Ravi","leaveType":"SICK","fromDate":"2026-12-16", ...}

4. Spring AI parses that JSON with Jackson into a LeaveRequest object   (like @RequestBody does)

5. The controller returns the record; Spring MVC writes it back to the client as JSON.
```

- `.content()` gives a `String`; `.entity(X.class)` gives an `X`.
- The model is still free text underneath. If it answers "Sorry, I can't" instead of JSON, step 4 throws and the
  client gets **502** (see 5.5). Proven by `ChatApiWebTest.leaveAnswersBadGatewayWhenTheModelReplyIsNotTheExpectedJson`.
- Run `LeaveControllerTest` to see the exact schema text Spring AI adds: the test prints what was sent.

### 5.5 Error handling (400 and 502)

```text
request ──> UserInput.require(...) ──blank / > 2000 chars──> ResponseStatusException ──> 400 problem+json
                 │ ok                                          (model never called, no tokens spent)
                 v
           chatClient...call() ──Gemini down / quota / bad key / reply not JSON──> RuntimeException ──> 502 problem+json
                 │ ok                                                               (cause logged, not returned)
                 v
               200
```

- `AiCallErrorHandler` extends Spring's `ResponseEntityExceptionHandler`. That base class already handles
  `ResponseStatusException` (our 400) and a missing parameter (also 400). Spring always picks the most specific
  handler, so only the remaining `RuntimeException`s reach `modelCallFailed(...)`, which answers 502.
- **Why 502 and not 500:** the fault is in the upstream model, not in this service's code and not in the client's request.
- **Why the cause is not returned:** provider error text can contain request details or part of the key. It is logged
  with `log.warn`, and the response carries a fixed message. Proven by
  `ChatApiWebTest.modelFailureIsBadGatewayAndDoesNotLeakTheProviderError`.

### 5.6 How the tests run with a stand-in model and no key

```text
Production:  Controller -> ChatClient -> Gemini ChatModel  -> internet (needs a key, costs money)
Tests:       Controller -> ChatClient -> StandInModel      -> returns a fixed reply, remembers the Prompt it got
```

- `ChatModel` is an interface whose main method is `call(Prompt)`. The tests implement it in a few lines
  (`StandInModel`, `RecordingModel`, `JsonModel`): store the `Prompt`, return a fixed `AssistantMessage`.
- So the tests check **what we own**: the exact messages sent, the filled template, the JSON mapping, the HTTP
  status codes, and that the model was called zero times for bad input.
- `AiChatApplicationTest` boots the whole app with `spring.ai.model.chat=none` (the Gemini model is not created, so no
  key is needed) and puts the stand-in model in its place.
- What these tests cannot check is the **quality** of Gemini's answers. That needs a manual run with a real key.

### 5.7 Chat memory (`ChatMemoryConfig`, `MemoryChatController`)

An LLM remembers nothing. Every call is a new, empty conversation. "Memory" means **we** send the earlier messages
again with every new question. Spring AI does that with an **advisor**: code that runs before and after the model
call, like a servlet `Filter` around a servlet.

**The JSP / servlet picture you already know:**

| Spring AI | Servlet world | Job |
|---|---|---|
| `ChatMemory` | `HttpSession` | holds the data of one conversation |
| `conversationId` | `JSESSIONID` cookie | says **whose** data to load |
| `MessageChatMemoryAdvisor` | a servlet `Filter` | loads before, saves after, the controller does not see it |
| `JdbcChatMemoryRepository` | session persistence in a DB (like JBoss storing sessions in a database) | where the data actually lives |
| `MessageWindowChatMemory` (20) | session size limit / timeout | how much is kept |

**One request, step by step** (`GET /memory-chat?conversationId=ravi-1&q=What is my name?`):

```text
1. Browser  -> MemoryChatController.chat("ravi-1", "What is my name?")
2. Controller: chatClient.prompt().user(q).advisors(a -> a.param(CONVERSATION_ID, "ravi-1")).call()
3. Advisor BEFORE the call:
     chatMemory.get("ravi-1")            -> SELECT ... FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id='ravi-1'
     -> [USER: My name is Ravi] [ASSISTANT: Nice to meet you, Ravi]
     puts them in front of the new question
     chatMemory.add("ravi-1", question)  -> the question is saved now, before the model answers
4. Model receives:  [USER: My name is Ravi] [ASSISTANT: Nice to meet you, Ravi] [USER: What is my name?]
5. Model answers:   "Your name is Ravi."
6. Advisor AFTER the call:
     chatMemory.add("ravi-1", answer)    -> keeps the last 20, writes them to the table
7. Controller returns "Your name is Ravi." to the browser
```

The controller code is almost the same as `/chat`. The only additions are the advisor (set once, in the constructor)
and the `conversationId` parameter (set per request). That is the point of an advisor: memory is added around the
call, not mixed into it.

**Why a window of 20 messages?** Every remembered message is sent again on every call, so it costs tokens and
time, and every model has a maximum prompt size (context window). 20 messages = the last 10 question/answer pairs.
Older ones are dropped. To remember facts for longer, you would summarise old messages or store facts separately
(that is what RAG is for).

**Why PostgreSQL and not RAM or local files?**

| Option | Restart | 2 servers behind a load balancer | Verdict |
|---|---|---|---|
| RAM (`InMemoryChatMemoryRepository`, the default) | history lost | each server has a different history | fine for tests only |
| Local files (for example `.gz` per conversation) | survives | server B cannot read server A's files; two requests writing the same file at once can corrupt it; you write the locking, cleanup and format yourself | not shared, not safe |
| PostgreSQL (`JdbcChatMemoryRepository`) | survives | every server reads the same table | chosen: shared, transactional, already running for `ai-engineering-api` |
| Redis | survives (if persisted) | shared | also good, and has expiry (TTL) built in; not used here to avoid another container |

This is the same reason clustered JBoss apps store sessions in a shared place instead of in one server's memory.

**Two users, one `conversationId`:** they would read and write the same history: mixed answers and a privacy leak.
The id must be unique per user and per conversation. In a real app you take it from the logged-in user (for example
`userId + ":" + chatNumber`), never only from a request parameter. Here there is no login (section 9), so the client
picks the id.

**Note about Spring AI 2.1:** `ChatMemory`, `MessageWindowChatMemory`, `JdbcChatMemoryRepository` and
`MessageChatMemoryAdvisor` are marked `@Deprecated` in 2.1. Spring AI is moving to a newer "session memory" module
(`spring-ai-session`, starter `spring-ai-starter-model-session-jdbc`). This service still uses `ChatMemory` because
it is the API most tutorials, docs and interview questions use, and the idea (advisor + id + store) is the same in the
new module. The classes carry `@SuppressWarnings("deprecation")` so the warning is visible in the code, not hidden.
Moving to session memory is a small, separate step.

### 5.8 Tool calling (`ToolChatController`, `ServerTools`) - Day 8

A model only knows what it learned in training. Ask "what time is it on the server?" and it can only guess. Tool
calling lets it **ask our code** for the real answer. A tool is a normal Java method marked `@Tool`.

```text
1. You:         GET /tool-chat?q=What is the time on the server?
2. Spring AI -> model:  the question + a menu of tools (name, description, inputs as JSON schema)
3. Model -> Spring AI:  "please call getServerTime with {}"      <- a request, NOT an answer. Nothing has run yet.
4. Spring AI:   finds the @Tool method getServerTime() and runs it -> "2026-12-20 02:11 IST"
5. Spring AI -> model:  [TOOL] getServerTime returned "2026-12-20 02:11 IST"
6. Model -> you:        "It's 2:11 AM on the server."
```

Steps 2 to 5 all happen inside one `.call()`. The model never runs our code; it can only ask. This is exactly what the
test prints (`ToolChatControllerTest`):

```text
tool menu: [getWeather, getServerTime]
[USER] What is the time on the server?
[ASSISTANT] please call getServerTime with {}
[TOOL] getServerTime returned: "2026-12-20 02:11 IST"
```

**Who runs the tool?** `ChatClient` adds a `ToolCallingAdvisor` by itself when `.tools(...)` is used (an advisor,
like the memory advisor of Day 5). It sees the "please call" reply, runs the method and calls the model again.

**Servlet picture:** the tool menu is like a list of REST endpoints you give a colleague; the model is the colleague
who can say "call GET /time for me", and Spring AI is the HTTP client that actually makes the call.

### 5.9 A tool with an input, and what the model sees when it fails (`LoanTools`) - Day 9

**How the value gets in.** From the parameter and its `@ToolParam` description, Spring AI builds this JSON schema and
sends it on the menu:

```json
{ "type": "object",
  "properties": { "loanId": { "type": "string", "description": "Loan id in the form L- and 4 digits, for example L-1001" } },
  "required": [ "loanId" ] }
```

The model replies `please call getLoanStatus with {"loanId":"L-1001"}`, and Spring AI turns that JSON into the
`String loanId` argument, the same way `@RequestParam` turns `?loanId=L-1001` into a String. That is why the
`@ToolParam` description matters: it is the only "documentation" the model reads.

**Three outcomes, three ways of answering:**

| Case | What the method does | What the model receives |
|---|---|---|
| Found (`L-1001`) | returns a text line | `"Loan L-1001: borrower Lakshmi SHG, Eluru, ... status ACTIVE"` |
| Not found (`L-9999`) | **returns** a `NOT_FOUND: ...` line, no exception | `"NOT_FOUND: there is no loan with id L-9999. Do not guess ..."` |
| Bad id (`1234`) | **throws** `IllegalArgumentException` | only the message: `Loan id '1234' is not valid. A loan id looks like L-1001.` |

- "Not found" is a normal answer, not an error, so it is returned. The system prompt and the line itself tell the
  model not to invent details. Without this, a model may make up a borrower and an amount.
- When a tool **throws**, Spring AI catches it and sends the exception **message** back to the model as the tool
  result. The HTTP request does not fail (no 502): the model reads the message and asks the user to fix the id.
  Because the model sees the message (and may repeat it to the user), never put SQL, stack traces or secrets in it.
- A returned `String` is converted to JSON, so it reaches the model inside quotes. A returned record would arrive as
  a JSON object.
- The id goes into SQL as a `?` parameter, so `L-1001' OR '1'='1` is just an unknown id (`LoanRepositoryTest`).

## 6. API walkthrough

All six endpoints are `GET`, open to anyone (no login, see section 9), and return `application/problem+json` on error.

### 6.1 `GET /chat?q=...`

| | |
|---|---|
| Who can call | anyone |
| Request | `GET /chat?q=What is an embedding?` |
| Response 200 | `text/plain`: `An embedding is a list of numbers that ...` |
| Errors | 400 missing / blank / over 2000 chars, 502 model failed |

**Flow:** `ChatController.chat()` -> `UserInput.require()` -> `ChatClient.prompt().user(...).call().content()` -> Gemini

1. Spring binds `q` from the query string. If it is missing, Spring answers 400 itself.
2. `UserInput.require(q, "q")` rejects blank or too-long text with 400 and strips surrounding spaces.
3. `chatClient.prompt().user(question)` builds a prompt with one USER message (no system message).
4. `.call()` sends it to Gemini; `.content()` returns the reply text.
5. The controller returns the text as `text/plain`.

| Interview angle | Answer from the code |
|---|---|
| Duplicate requests / idempotency | Not idempotent in cost: every call is a new, billed model call and may give a different answer. There is no cache, so the same question twice means two calls. Nothing is stored, so nothing is duplicated. |
| Concurrency | No shared mutable state. The `ChatClient` is built once and shared; each `.prompt()` is a separate request. |
| Transactions | None - no database. |
| Validation | `@RequestParam` (required) + `UserInput.require` (not blank, at most 2000 chars), all before the model call. |
| Failure handling | Gemini down, quota exceeded, wrong key -> exception -> `AiCallErrorHandler.modelCallFailed` -> 502. No retry or timeout is configured here; library defaults apply. |
| Caching | None. |
| Security | No authentication. Provider error text is never returned to the caller. |

### 6.2 `GET /explain?topic=...&level=...`

| | |
|---|---|
| Who can call | anyone |
| Request | `GET /explain?topic=embeddings&level=beginner` (`level` is optional, default `beginner`) |
| Response 200 | `text/plain`: a short tutor-style answer (at most 3 points and one example, as the system prompt asks) |
| Errors | 400 missing topic / blank / over 2000 chars, 502 model failed |

**Flow:** `PromptController.explain()` -> `UserInput.require()` (twice) -> `ChatClient` with `defaultSystem(tutor-system.st)` + template `explain.st` -> Gemini

1. In the constructor (once): `builder.defaultSystem(tutorSystem).build()`, so every call from this client starts with the tutor system message.
2. Per request: `UserInput.require` checks `topic` and `level`.
3. `.user(userMessage -> userMessage.text(explainTemplate).param("topic", ...).param("level", ...))` fills `{topic}` and `{level}` in `explain.st`.
4. The prompt sent is `[SYSTEM: tutor rules] [USER: filled template]`.
5. `.call().content()` returns the reply text.

| Interview angle | Answer from the code |
|---|---|
| Duplicate requests | Same as `/chat`: each call is a new billed call, no cache. |
| Concurrency | The system prompt is set once on this controller's own client; per-request values go in through `.param`, so requests do not share filled text. |
| Validation | Both parameters checked by `UserInput.require`. `level` defaults to `beginner`. |
| Failure handling | 502 on any model failure. A missing prompt file would fail on the first call; `AiChatApplicationTest` calls `explain` through the real context, so that mistake fails the build. |
| Prompt injection | Not handled. The user's `topic` goes into the user message, not the system message, which keeps it apart from the rules but does not stop a user from trying to override them. |
| Security | No authentication. |

### 6.3 `GET /leave?text=...`

| | |
|---|---|
| Who can call | anyone |
| Request | `GET /leave?text=Hi, this is Ravi. I have fever, need leave tomorrow and day after.` |
| Response 200 | `application/json`: `{"employeeName":"Ravi","leaveType":"SICK","fromDate":"2026-12-16","toDate":"2026-12-17","days":2,"reason":"fever"}` |
| Errors | 400 missing / blank / over 2000 chars, 502 model failed **or** reply was not the expected JSON |

**Flow:** `LeaveController.parse()` -> `UserInput.require()` -> `ChatClient` with system `leave-system.st` (+ `{today}`) -> `.entity(LeaveRequest.class)` -> Gemini -> JSON -> `LeaveRequest`

1. `UserInput.require(text, "text")` checks the input.
2. `today = LocalDate.now().toString()` - the server's date, so "tomorrow" can be resolved.
3. `.system(systemMessage -> systemMessage.text(leaveSystem).param("today", today))` - the rules (allowed leave types, how to count days, "unknown" if there is no name).
4. `.user(leaveText)` - the employee's text.
5. `.entity(LeaveRequest.class)` - Spring AI appends the JSON schema instruction, calls Gemini, and parses the reply into the record.
6. The record is returned; Spring MVC writes it as JSON.

| Interview angle | Answer from the code |
|---|---|
| Duplicate requests | Nothing is saved, so a duplicate request creates no duplicate record - it only costs another model call. |
| Concurrency | No shared state; `today` is computed per request. |
| Validation | Input: `UserInput.require`. Output: only "is it JSON that fits the record" (Jackson). The values are **not** checked (for example `toDate` before `fromDate`, or `days` not matching the dates). |
| Failure handling | Model failure or unreadable JSON -> 502. There is no retry that feeds the parse error back to the model. |
| Time zone | `LocalDate.now()` uses the server's default time zone. |
| Security | No authentication. |

### 6.4 `GET /memory-chat?conversationId=...&q=...`

| | |
|---|---|
| Who can call | anyone |
| Request | `GET /memory-chat?conversationId=ravi-1&q=My name is Ravi`, then `GET /memory-chat?conversationId=ravi-1&q=What is my name?` |
| Response 200 | `text/plain`: the model's answer, for example `Your name is Ravi.` |
| Errors | 400 `conversationId` missing / blank / over 36 characters, 400 `q` missing / blank / over 2000 chars, 502 model failed |

**Flow:** `MemoryChatController.chat()` -> `UserInput.require()` x2 -> `ChatClient` + `MessageChatMemoryAdvisor` (load history) -> Gemini -> advisor saves question + answer -> text

1. `UserInput.require(conversationId, "conversationId")`, then the 36-character check (the column is `VARCHAR(36)`;
   without the check a long id would fail inside the database as a 500).
2. `UserInput.require(q, "q")`.
3. `.advisors(advisor -> advisor.param(ChatMemory.CONVERSATION_ID, id))` tells the advisor whose history to use.
4. The advisor loads the last messages of that id from PostgreSQL and puts them before the question.
5. The advisor stores the question before the call; after Gemini answers it stores the answer (window of 20).
6. `.content()` returns the answer as text.

| Interview angle | Answer from the code |
|---|---|
| Duplicate requests | The same question sent twice is stored twice (4 rows) and costs two model calls. There is no idempotency key. |
| Concurrency | Different ids never touch each other's rows. Two requests with the **same** id at the same moment can both read the old history, and the later save wins, so one turn can be lost. Fix if needed: one request at a time per conversation (lock, or a queue per id). |
| Validation | Both parameters checked before any model or database call (the web test proves the model is called 0 times). |
| Failure handling | The question is saved before the model call. If Gemini fails, the "after" step does not run, so the history keeps the question with no answer, and the client gets 502. If PostgreSQL is down, the call fails before the model is reached. |
| Restart | History survives a restart, because it is in PostgreSQL (`MemoryChatIntegrationTest.historyIsStoredInPostgresAndSurvivesARestart`). |
| Security | No authentication: anyone who knows or guesses an id can read that conversation through the model. |

### 6.5 `GET /tool-chat?q=...`

| | |
|---|---|
| Who can call | anyone |
| Request | `GET /tool-chat?q=What is the time on the server?` or `?q=What is the weather in Hyderabad?` |
| Response 200 | `text/plain`, for example `It's 2:11 AM on the server.` |
| Errors | 400 `q` missing / blank / over 2000 chars, 502 model failed |

**Flow:** `ToolChatController.chat()` -> `UserInput.require()` -> `ChatClient.prompt().user(q).tools(serverTools)` -> Gemini asks for a tool -> `ServerTools` method runs -> Gemini answers -> text

| Interview angle | Answer from the code |
|---|---|
| Cost | A question that uses a tool costs **two** model calls. One that needs no tool costs one (`noToolNeededMeansOneModelCall`). |
| Concurrency | `ServerTools` has no state, so one shared instance is safe. |
| Proof the model used the tool | The `[tool] ...` line prints in the console only when Spring AI ran the method. |
| Security | No authentication. Tools here only read; a tool that changes data would need checks of its own. |

### 6.6 `GET /loan-chat?q=...`

| | |
|---|---|
| Who can call | anyone |
| Request | `GET /loan-chat?q=What is the status of loan L-1001?` (also try `L-9999` and `loan 1234`) |
| Response 200 | `text/plain`, for example `Loan L-1001 for Lakshmi SHG is active, 12,000 rupees outstanding, next due 5 Jan 2027.` |
| Errors | 400 `q` missing / blank / over 2000 chars, 502 model failed. A bad or unknown loan id is **not** an HTTP error: the model explains it. |

**Flow:** `LoanChatController.chat()` -> `ChatClient` (system `loan-system.st` + `defaultTools(loanTools)`) -> Gemini asks `getLoanStatus({"loanId":...})` -> `LoanTools` -> `LoanRepository` (H2) -> result text -> Gemini answers

| Interview angle | Answer from the code |
|---|---|
| Validation | The question: `UserInput.require`. The loan id: checked **inside the tool** (`L-` + 4 digits), because the model, not the user, fills it. |
| Not found | Returned as a `NOT_FOUND` line, not thrown: it is an expected answer. |
| Failure handling | A thrown exception becomes the tool result (message only). A database down would also come back as a message; in production you would log it and return a generic "try again later". |
| SQL injection | `?` parameter in `JdbcTemplate.query`, tested. |
| Hallucination | System prompt: "Never invent loan details". The tool's NOT_FOUND line repeats it. |
| Security | No authentication: anyone can ask about any loan id. A real service would check who is asking before the tool runs. |

## 7. Cross-cutting

| Topic | How it works here |
|---|---|
| Security | None. No login, no roles. Do not expose this service: every request spends tokens on your key. |
| API key | `application-local.properties` (git-ignored), loaded because `application.properties` sets `spring.profiles.active=local`. The repo ships only `application-local.properties.example`. |
| Error handling | `AiCallErrorHandler` (section 5.5). All errors are problem+json. |
| Caching | None. |
| Rate limiting / retries / timeouts | None configured in this service; Spring AI and client library defaults apply. |
| Logging | Only failed model calls are logged (`log.warn` with the exception). Our code never logs the user's text. |

## 8. How to run and how to test

### Run

0. `/memory-chat` needs PostgreSQL. From the repo root: `cp .env.example .env` (once), then `docker compose up -d`.
   The app reads the same `.env` for the database user and password.
1. Get a Gemini API key (Google AI Studio).
2. Copy `src/main/resources/application-local.properties.example` to `application-local.properties` in the same folder
   and put the key in it. That file is git-ignored, so the key never reaches GitHub.
3. Start it:

```bash
cd services/ai-chat
./mvnw spring-boot:run            # Windows: mvnw.cmd spring-boot:run
```

```bash
curl -s "localhost:8080/chat?q=What%20is%20an%20embedding%3F"
curl -s "localhost:8080/explain?topic=embeddings&level=beginner"
curl -s "localhost:8080/leave?text=Hi,%20this%20is%20Ravi.%20Fever,%20need%20leave%20tomorrow%20and%20day%20after."
curl -s "localhost:8080/memory-chat?conversationId=ravi-1&q=My%20name%20is%20Ravi"
curl -s "localhost:8080/memory-chat?conversationId=ravi-1&q=What%20is%20my%20name%3F"
curl -s "localhost:8080/memory-chat?conversationId=sita-1&q=What%20is%20my%20name%3F"   # different id: does not know
curl -s "localhost:8080/tool-chat?q=What%20is%20the%20time%20on%20the%20server%3F"
curl -s "localhost:8080/loan-chat?q=What%20is%20the%20status%20of%20loan%20L-1001%3F"
curl -s "localhost:8080/loan-chat?q=What%20is%20the%20status%20of%20loan%20L-9999%3F"        # not found
```

In Git Bash `curl` may print nothing; open the same addresses in Chrome instead.

`ai-engineering-api` also uses port 8080: run one at a time, or add `-Dspring-boot.run.arguments=--server.port=8081`.

### Test

```bash
./mvnw verify      # 33 tests, no key; Docker must be running (Testcontainers starts a throw-away PostgreSQL)
```

| Test class | What it proves |
|---|---|
| `PromptControllerTest` | the system prompt is sent first and the template placeholders are filled (no `{topic}` left) |
| `LeaveControllerTest` | Spring AI adds the JSON schema to the prompt, `{today}` is filled, and the JSON reply is mapped onto `LeaveRequest` (it prints both, so you can see them) |
| `AiChatApplicationTest` | the real app starts without an API key (with a throw-away PostgreSQL), finds the prompt files, and each controller gets a fresh `ChatClient.Builder` (no system prompt leak) |
| `ChatApiWebTest` | the HTTP layer of all four endpoints: parameter binding, 400 before any model call (model called 0 times), JSON output of `/leave`, 502 on model failure or unreadable reply, provider error text not leaked, `/memory-chat` sends the earlier turn (in-memory store here) |
| `ToolChatControllerTest` | Day 8: both tools are on the menu, the model's "please call" makes Spring AI run our method and send the result back (2 model calls), no tool = 1 call (prints the conversation) |
| `LoanChatControllerTest` | Day 9: the input schema the model sees, found / NOT_FOUND / bad id (tool throws, model gets only the message, no HTTP error) (prints each conversation) |
| `LoanRepositoryTest` | the H2 table: found, closed loan has no due date, unknown id is empty, SQL in the id is harmless |
| `MemoryChatIntegrationTest` | with real PostgreSQL: the same id sends the earlier messages to the model, different ids share nothing, rows are in `SPRING_AI_CHAT_MEMORY` and survive a "restart", only the last 20 messages are kept (it prints what was sent to the model) |

## 9. Not implemented / known limits

- **No authentication, no per-user rate limit.** Anyone who can reach the port spends your tokens.
- **No retry, timeout or circuit breaker** configured in this service. A failed call becomes a 502 straight away.
- **No output validation** beyond "parses into the record" (dates in order, `days` matching the range are not checked).
- **No prompt-injection defence** beyond keeping the rules in the system message.
- **Memory only on `/memory-chat`**, and the `conversationId` comes from the client, not from a login. No expiry: old conversations stay in the table until deleted.
- **Tools are read-only practice tools** with fake data; there is no confirmation step before a tool runs.
- **No token or cost metrics.**
- **Gemini is only exercised manually.** Tests and CI use a stand-in model.

Interview Q&A for this service: [docs/interview/chat-and-prompts.md](../../docs/interview/chat-and-prompts.md).

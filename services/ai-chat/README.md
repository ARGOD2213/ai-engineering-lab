# ai-chat (KT document)

## 1. What this service does

A small Spring Boot service for learning the **chat** side of Spring AI. It sends text to an LLM (Google Gemini)
and returns the answer, in three steps of growing difficulty:

- `GET /chat` - send one question, get the answer as plain text.
- `GET /explain` - the same, but with a **system prompt** (fixed rules) and a **prompt template** (a text with `{holes}`).
- `GET /leave` - **structured output**: free text in, a typed Java object (`LeaveRequest`) out, as JSON.

There is no database. The service keeps no state between requests. It is separate from `ai-engineering-api` on
purpose: that service has embeddings and search but no LLM.

| | |
|---|---|
| Java | 25 |
| Spring Boot | 4.2.0 (`spring-boot-starter-web`) |
| Spring AI | 2.1.0 (`ChatClient`, prompt templates, structured output) |
| Model | Google Gemini via `spring-ai-starter-model-google-genai` |
| Database | none |
| Tests | JUnit 5, AssertJ, MockMvc (`@WebMvcTest`), `@SpringBootTest`; a stand-in model, no key needed |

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
│   ├── UserInput.java                        input check shared by all endpoints (400 if blank / > 2000 chars)
│   └── AiCallErrorHandler.java               @RestControllerAdvice: 400 / 502 as problem+json
├── src/main/resources/
│   ├── application.properties                only: spring.profiles.active=local
│   ├── application-local.properties.example  copy to application-local.properties and put your key in it
│   └── prompts/
│       ├── tutor-system.st                   system prompt for /explain (who the model is, how to answer)
│       ├── explain.st                        user template for /explain, holes {topic} and {level}
│       └── leave-system.st                   system prompt for /leave, hole {today}
└── src/test/java/com/aiengineeringlab/chat/  4 test classes, all with a stand-in model (see section 8)
```

## 4. Database

None. Nothing is stored and every request is independent. So there are no tables, indexes, transactions or locks
here; the "duplicate" and "concurrency" questions are answered per endpoint in section 6, in terms of model calls.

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

## 6. API walkthrough

All three endpoints are `GET`, open to anyone (no login, see section 9), and return `application/problem+json` on error.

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
```

`ai-engineering-api` also uses port 8080: run one at a time, or add `-Dspring-boot.run.arguments=--server.port=8081`.

### Test

```bash
./mvnw verify      # 13 tests, no key, no network
```

| Test class | What it proves |
|---|---|
| `PromptControllerTest` | the system prompt is sent first and the template placeholders are filled (no `{topic}` left) |
| `LeaveControllerTest` | Spring AI adds the JSON schema to the prompt, `{today}` is filled, and the JSON reply is mapped onto `LeaveRequest` (it prints both, so you can see them) |
| `AiChatApplicationTest` | the real app starts without an API key, finds the prompt files, and each controller gets a fresh `ChatClient.Builder` (no system prompt leak) |
| `ChatApiWebTest` | the HTTP layer of all three endpoints: parameter binding, 400 before any model call (model called 0 times), JSON output of `/leave`, 502 on model failure or unreadable reply, provider error text not leaked |

## 9. Not implemented / known limits

- **No authentication, no per-user rate limit.** Anyone who can reach the port spends your tokens.
- **No retry, timeout or circuit breaker** configured in this service. A failed call becomes a 502 straight away.
- **No output validation** beyond "parses into the record" (dates in order, `days` matching the range are not checked).
- **No prompt-injection defence** beyond keeping the rules in the system message.
- **No conversation memory**: each request is independent; the model does not remember earlier questions.
- **No token or cost metrics.**
- **Gemini is only exercised manually.** Tests and CI use a stand-in model.

Interview Q&A for this service: [docs/interview/chat-and-prompts.md](../../docs/interview/chat-and-prompts.md).

# ai-chat

A small Spring Boot service for learning the **chat** side of Spring AI: calling an LLM (Google Gemini)
through `ChatClient`, steering it with prompts, and getting typed Java objects back.
It is separate from `ai-engineering-api` on purpose: that service has no LLM (embeddings and search only).

| | |
|---|---|
| Java | 25 |
| Spring Boot | 4.2.0 |
| Spring AI | 2.1.0 (`ChatClient`, prompt templates, structured output) |
| Model | Google Gemini via `spring-ai-starter-model-google-genai` |

## What each endpoint teaches

| Step | Endpoint | Spring AI idea | Code |
|---|---|---|---|
| Day 2 | `GET /chat?q=...` | Smallest possible call: user message in, `.content()` (a `String`) out | `ChatController` |
| Day 3 | `GET /explain?topic=...&level=...` | **System prompt** (fixed rules on every call, `defaultSystem`) + **prompt template** with `{placeholders}` filled per request | `PromptController`, `prompts/tutor-system.st`, `prompts/explain.st` |
| Day 4 | `GET /leave?text=...` | **Structured output**: `.entity(LeaveRequest.class)` adds a JSON schema to the prompt and maps the JSON reply onto a Java record | `LeaveController`, `LeaveRequest`, `prompts/leave-system.st` |

```mermaid
sequenceDiagram
    participant C as Client
    participant L as LeaveController
    participant CC as ChatClient
    participant G as Gemini
    C->>L: GET /leave?text=fever, need leave tomorrow
    L->>L: UserInput.require(text) (400 if blank or > 2000 chars)
    L->>CC: system(leave-system.st, today) + user(text) + entity(LeaveRequest)
    CC->>G: system + user + "reply as JSON matching this schema"
    G-->>CC: {"employeeName":"Ravi","leaveType":"SICK",...}
    CC-->>L: LeaveRequest record (Jackson)
    L-->>C: 200 JSON
```

## Run

1. Get a Gemini API key (Google AI Studio).
2. Copy `src/main/resources/application-local.properties.example` to `application-local.properties` in the same folder
   and put the key in it. That file is git-ignored (service and repository `.gitignore`), so the key never reaches GitHub.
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

## Errors

All errors are `application/problem+json` (RFC 9457), from `AiCallErrorHandler`:

| Case | Status |
|---|---|
| Missing, blank or over-2000-character parameter | 400 (checked before the model is called, so no tokens are spent) |
| Model call fails (network, quota, wrong key) | 502 |
| Model reply is not the JSON `.entity()` expects | 502 |

For a 502 the real cause is logged; the response body never echoes the provider's error text.

## Tests

```bash
./mvnw verify
```

No API key and no network are needed: every test replaces Gemini with a stand-in `ChatModel`.

| Test | What it proves |
|---|---|
| `PromptControllerTest` | the system prompt is sent first and the template placeholders are filled |
| `LeaveControllerTest` | Spring AI adds the JSON schema to the prompt and maps the reply onto `LeaveRequest` |
| `AiChatApplicationTest` | the real application context starts without an API key (Gemini switched off, stand-in model in its place), and Spring AI's auto-configured `ChatClient.Builder` is a fresh instance per controller |
| `ChatApiWebTest` | the HTTP layer of all three endpoints: parameter binding, 400 before any model call, JSON output, 502 on model failure or unreadable reply, no leak of provider errors |

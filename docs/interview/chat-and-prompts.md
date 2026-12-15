# Interview prep: calling an LLM from Spring (ChatClient, prompts, structured output)

Answer in your own words first, then check. Each answer links to something in `services/ai-chat`.

## Fundamentals

**1. What is `ChatClient` and how is it different from `ChatModel`?**
`ChatModel` is the low-level port to one provider (Gemini here): it takes a `Prompt` (a list of messages) and returns a
`ChatResponse`. `ChatClient` is the fluent API on top: `.prompt().system(...).user(...).call().content()`. It builds
the `Prompt`, calls the model, and converts the answer. Controllers use `ChatClient`; tests replace the `ChatModel`.

**2. Where does the `ChatClient.Builder` come from, and why is it a prototype?**
Spring AI auto-configures a `ChatClient.Builder` for the chat model on the classpath, in prototype scope: every
injection point gets its own builder. That matters here because `PromptController` calls `defaultSystem(...)` on its
builder; with a shared builder, `/chat` would suddenly get the tutor system prompt too.
`ChatApiWebTest.chatHasNoSystemPromptEvenThoughPromptControllerSetsOne` and
`AiChatApplicationTest.theAutoConfiguredBuilderIsAFreshInstancePerInjection` check exactly that.

**3. System prompt vs user prompt?**
The system message holds the fixed rules (who the model is, how to answer) and is sent first on every call
(`tutor-system.st` via `defaultSystem`). The user message is the per-request input. Keeping rules in the system
message stops the user's text from being mixed with your instructions.

**4. What is a prompt template?**
A text file with placeholders (`explain.st`: `Explain {topic} to a {level} Java developer.`). Spring AI fills them
per request with `.param("topic", ...)`. It keeps prompt wording out of Java code, like SQL in a repository file.
`PromptControllerTest` asserts no `{topic}` is left in what is sent.

**5. How does `.entity(LeaveRequest.class)` work?**
Spring AI derives a JSON schema from the record, appends "reply with JSON matching this schema" to the prompt, then
parses the reply with Jackson into the record. The model is still free text underneath, so the reply can be wrong
or not JSON at all. `LeaveControllerTest` shows the schema in the sent prompt and the mapped record.

**6. Why does `/leave` put today's date into the system prompt?**
The model doesn't know what day it is. "Tomorrow" can only become a real date if the prompt says what today is
(`param("today", LocalDate.now())`).

## Engineering

**7. The model replies with something that isn't valid JSON. What happens?**
The conversion throws; `AiCallErrorHandler` turns it into `502 Bad Gateway` (problem+json): the upstream gave an
unusable answer, the client did nothing wrong. Tested in `ChatApiWebTest.leaveAnswersBadGatewayWhenTheModelReplyIsNotTheExpectedJson`.
Next steps in a real system: retry once with the parse error fed back, or validate fields (dates in order, days > 0).

**8. Gemini is down or the key is wrong. What does the caller see?**
`502` with a generic message. The provider's error text is logged, never returned, because it can contain request
details (`modelFailureIsBadGatewayAndDoesNotLeakTheProviderError`).

**9. Why reject blank and very long input before calling the model?**
Every call costs tokens and latency. A blank prompt is a wasted call; a huge one is an expensive one. `UserInput`
returns `400` first, and the tests assert the model was called zero times.

**10. How do you test code that calls an LLM without a key, network or cost?**
Replace the `ChatModel` with a stand-in that records the `Prompt` and returns a fixed reply. You then test what you
own: the exact messages sent, template filling, JSON mapping, HTTP status codes. What you can't test this way is
answer quality; that needs an evaluation set against the real model (as `ai-engineering-api` does for retrieval).

**11. Where is the API key, and how do you keep it out of Git?**
In `application-local.properties`, activated by `spring.profiles.active=local` and ignored by both the service
and repository `.gitignore`. The repo ships `application-local.properties.example` with a placeholder. CI needs no
key because every test uses the stand-in model.

**12. What's missing before this could face real users?**
Authentication and per-user rate limits (each request spends money), timeouts and a retry policy with backoff for
transient errors, token/cost metrics, and prompt-injection handling for user text that tries to override the system
prompt.

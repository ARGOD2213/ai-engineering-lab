# Leave Bot (practice)

A small Spring Boot + Spring AI chat app that calls a local model through Ollama.
Used to learn, step by step: prompts, temperature, documents in the prompt (RAG basics),
and chat memory per browser session.

Stack: Java 17+, Spring Boot 3.5, Spring AI 1.1, Ollama (`qwen2.5:1.5b` / `qwen2.5:3b`).

## Run (Windows)

```powershell
ollama pull qwen2.5:1.5b
cd services\leave-bot
.\mvnw.cmd spring-boot:run
```

Open http://localhost:8080

## What is where

| File | Job |
|---|---|
| `ChatController.java` | Builds the prompt, calls the model, returns answer + token counts |
| `AiConfig.java` | Chat memory (last 10 messages, in RAM) and the memory advisor |
| `DocumentStore.java` | Loads the practice rule files and pastes them into the prompt |
| `docs/*.txt` | Made-up practice leave rules (not real SERP/AP rules) |
| `static/index.html` | Chat page: model, temperature, documents, memory, instructions |

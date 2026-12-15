package com.aiengineeringlab.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Day 2: the smallest possible model call.
 *
 * One user message goes in, the model's reply comes back as a plain String.
 * No system prompt, no template, no structured output.
 *
 * Try: GET /chat?q=What is an embedding?
 */
@RestController
public class ChatController {

    private final ChatClient chatClient;

    public ChatController(ChatClient.Builder builder) {
        // Spring AI gives every injection point its own fresh builder, so nothing configured
        // in another controller (for example PromptController's system prompt) leaks in here.
        this.chatClient = builder.build();
    }

    @GetMapping(value = "/chat", produces = MediaType.TEXT_PLAIN_VALUE)
    public String chat(@RequestParam String q) {
        // Step 1: reject blank or oversized input with 400 before we spend a (billed) model call.
        String question = UserInput.require(q, "q");

        // Step 2: build the prompt (one user message), send it, and read the reply as text.
        String answer = chatClient.prompt()
                .user(question)
                .call()
                .content();

        return answer;
    }
}

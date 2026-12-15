package com.aiengineeringlab.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Day 3: system prompt + prompt template.
 *
 * System prompt = fixed rules the model follows on every call (who it is, how to answer).
 * Prompt template = a user message with {placeholders} that we fill per request.
 *
 * Try: GET /explain?topic=embeddings&level=beginner
 */
@RestController
public class PromptController {

    private final ChatClient chatClient;
    private final Resource explainTemplate;

    public PromptController(ChatClient.Builder builder,
                            @Value("classpath:prompts/tutor-system.st") Resource tutorSystem,
                            @Value("classpath:prompts/explain.st") Resource explainTemplate) {
        // defaultSystem: sent as the "system" message on every call from this client
        this.chatClient = builder.defaultSystem(tutorSystem).build();
        this.explainTemplate = explainTemplate;
    }

    @GetMapping(value = "/explain", produces = MediaType.TEXT_PLAIN_VALUE)
    public String explain(@RequestParam String topic,
                          @RequestParam(defaultValue = "beginner") String level) {
        // Step 1: validate both values before the model is called (400 on bad input).
        String checkedTopic = UserInput.require(topic, "topic");
        String checkedLevel = UserInput.require(level, "level");

        // Step 2: fill the template. explain.st contains {topic} and {level};
        // each .param(name, value) replaces one placeholder with the real value.
        // The system prompt is not set here: defaultSystem(...) in the constructor adds it to every call.
        String answer = chatClient.prompt()
                .user(userMessage -> userMessage
                        .text(explainTemplate)
                        .param("topic", checkedTopic)
                        .param("level", checkedLevel))
                .call()
                .content();

        return answer;
    }
}

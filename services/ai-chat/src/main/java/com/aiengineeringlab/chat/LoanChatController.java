package com.aiengineeringlab.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Day 9: a tool with an input, backed by a database, that fails politely.
 *
 * defaultSystem (Day 3) sets the rules, defaultTools puts getLoanStatus on the menu of every call.
 *
 * Try in Chrome:
 *   /loan-chat?q=What is the status of loan L-1001?     (found)
 *   /loan-chat?q=How much is left on loan L-1002?        (found, overdue)
 *   /loan-chat?q=What is the status of loan L-9999?      (NOT_FOUND line, the model asks you to check the id)
 *   /loan-chat?q=Check loan 1234 please                  (bad id: the tool throws, the model sees the message)
 */
@RestController
public class LoanChatController {

    private final ChatClient chatClient;

    public LoanChatController(ChatClient.Builder builder,
                              LoanTools loanTools,
                              @Value("classpath:prompts/loan-system.st") Resource loanSystem) {
        this.chatClient = builder
                .defaultSystem(loanSystem)
                .defaultTools(loanTools)
                .build();
    }

    @GetMapping(value = "/loan-chat", produces = MediaType.TEXT_PLAIN_VALUE)
    public String chat(@RequestParam String q) {
        String question = UserInput.require(q, "q");

        String answer = chatClient.prompt()
                .user(question)
                .call()
                .content();

        return answer;
    }
}

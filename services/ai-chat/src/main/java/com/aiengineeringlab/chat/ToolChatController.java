package com.aiengineeringlab.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Day 8: tool calling.
 *
 * Same as /chat, plus one line: .tools(serverTools). Inside that single .call(), Spring AI may talk to the model
 * twice: first the model asks for a tool, Spring AI runs it, then the model writes the final answer.
 *
 * Try in Chrome:
 *   /tool-chat?q=What is the time on the server?
 *   /tool-chat?q=What is the weather in Hyderabad?
 *   /tool-chat?q=What is 2 plus 2?        (no tool needed, the model answers directly)
 */
@RestController
public class ToolChatController {

    private final ChatClient chatClient;
    private final ServerTools serverTools = new ServerTools();

    public ToolChatController(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    @GetMapping(value = "/tool-chat", produces = MediaType.TEXT_PLAIN_VALUE)
    public String chat(@RequestParam String q) {
        String question = UserInput.require(q, "q");

        // .tools(...) puts the @Tool methods of ServerTools on the menu for this one call.
        String answer = chatClient.prompt()
                .user(question)
                .tools(serverTools)
                .call()
                .content();

        return answer;
    }
}

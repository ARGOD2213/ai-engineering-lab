package com.aiengineeringlab.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Day 5: chat memory. The model itself remembers nothing between calls, so we send the earlier
 * messages of the same conversation along with every new question.
 *
 * Try in Chrome, one after the other:
 *   /memory-chat?conversationId=ravi-1&q=My name is Ravi
 *   /memory-chat?conversationId=ravi-1&q=What is my name?     -> remembers Ravi
 *   /memory-chat?conversationId=sita-1&q=What is my name?     -> does not know (different conversation)
 */
@RestController
@SuppressWarnings("deprecation") // ChatMemory is deprecated in Spring AI 2.1 (see README section 5.7)
public class MemoryChatController {

    /** The SPRING_AI_CHAT_MEMORY.conversation_id column is VARCHAR(36), so longer ids cannot be stored. */
    static final int MAX_CONVERSATION_ID_CHARS = 36;

    private final ChatClient chatClient;

    public MemoryChatController(ChatClient.Builder builder, ChatMemory chatMemory) {
        // The advisor wraps every call from this client:
        //   before the call: load this conversation's saved messages and put them in front of the new question
        //   after the call:  save the new question and the model's answer
        MessageChatMemoryAdvisor memoryAdvisor = MessageChatMemoryAdvisor.builder(chatMemory).build();
        this.chatClient = builder.defaultAdvisors(memoryAdvisor).build();
    }

    @GetMapping(value = "/memory-chat", produces = MediaType.TEXT_PLAIN_VALUE)
    public String chat(@RequestParam String conversationId, @RequestParam String q) {
        // Step 1: check both inputs before we spend a model call (400 if bad).
        String id = UserInput.require(conversationId, "conversationId");
        if (id.length() > MAX_CONVERSATION_ID_CHARS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "conversationId must be at most " + MAX_CONVERSATION_ID_CHARS + " characters");
        }
        String question = UserInput.require(q, "q");

        // Step 2: tell the advisor which conversation this request belongs to.
        // Same id = same history (like the same JSESSIONID = same HttpSession).
        String answer = chatClient.prompt()
                .user(question)
                .advisors(advisor -> advisor.param(ChatMemory.CONVERSATION_ID, id))
                .call()
                .content();

        return answer;
    }
}

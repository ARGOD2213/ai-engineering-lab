package com.aiengineeringlab.chat;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Day 5: where the conversation history lives and how much of it is kept.
 *
 * - ChatMemoryRepository: the storage. The JDBC starter creates a JdbcChatMemoryRepository that reads and writes
 *   the SPRING_AI_CHAT_MEMORY table in PostgreSQL (the same database ai-engineering-api uses).
 * - MessageWindowChatMemory: the rule on top of the storage. It keeps only the last MAX_MESSAGES messages of
 *   each conversation, so the prompt (and the token bill) cannot grow without limit.
 *
 * Spring AI would create a ChatMemory with the same default on its own. We declare it here so the window size
 * is visible in our code instead of hidden in auto-configuration.
 */
@Configuration
@SuppressWarnings("deprecation") // ChatMemory is deprecated in Spring AI 2.1 (see README section 5.7)
class ChatMemoryConfig {

    /** 20 messages = about 10 questions and 10 answers. Older messages are dropped from the prompt. */
    static final int MAX_MESSAGES = 20;

    @Bean
    ChatMemory chatMemory(ChatMemoryRepository chatMemoryRepository) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(chatMemoryRepository)
                .maxMessages(MAX_MESSAGES)
                .build();
    }
}

package com.aiengineeringlab.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Day 5: chat memory end to end, with a real PostgreSQL (Testcontainers) and a stand-in model instead of Gemini.
 *
 * The stand-in model records every prompt it receives, so we can see exactly which earlier messages
 * the memory advisor added in front of the new question.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.ai.model.chat=none",
        "spring.ai.model.embedding.text=none"
})
@Import({PostgresTestcontainersConfiguration.class, MemoryChatIntegrationTest.Config.class})
@SuppressWarnings("deprecation") // ChatMemory is deprecated in Spring AI 2.1 (see README section 5.7)
class MemoryChatIntegrationTest {

    /** Answers "answer 1", "answer 2", ... and remembers the last prompt it got. */
    static class StandInModel implements ChatModel {
        Prompt lastPrompt;
        int calls;

        @Override
        public ChatResponse call(Prompt prompt) {
            this.lastPrompt = prompt;
            this.calls++;
            return new ChatResponse(List.of(new Generation(new AssistantMessage("answer " + calls))));
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        StandInModel standInModel() {
            return new StandInModel();
        }
    }

    @Autowired
    MemoryChatController controller;

    @Autowired
    StandInModel model;

    @Autowired
    ChatMemoryRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void secondQuestionInTheSameConversationCarriesTheFirstOne() {
        controller.chat("ravi-1", "My name is Ravi");
        controller.chat("ravi-1", "What is my name?");

        List<Message> sent = model.lastPrompt.getInstructions();
        printPrompt("ravi-1, second question", sent);

        // History first, new question last: [USER: My name is Ravi] [ASSISTANT: answer ...] [USER: What is my name?]
        assertThat(sent).hasSize(3);
        assertThat(sent.get(0).getMessageType()).isEqualTo(MessageType.USER);
        assertThat(sent.get(0).getText()).isEqualTo("My name is Ravi");
        assertThat(sent.get(1).getMessageType()).isEqualTo(MessageType.ASSISTANT);
        assertThat(sent.get(2).getText()).isEqualTo("What is my name?");
    }

    @Test
    void differentConversationsNeverSeeEachOthersHistory() {
        controller.chat("sita-1", "My name is Sita");
        controller.chat("arjun-1", "What is my name?");

        List<Message> sent = model.lastPrompt.getInstructions();
        printPrompt("arjun-1, first question", sent);

        // Only arjun-1's own question: nothing from sita-1 leaked in.
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getText()).isEqualTo("What is my name?");
        assertThat(sent).noneMatch(m -> m.getText().contains("Sita"));
    }

    @Test
    void historyIsStoredInPostgresAndSurvivesARestart() {
        controller.chat("kiran-1", "My name is Kiran");
        controller.chat("kiran-1", "I work on JBoss");

        // 2 questions + 2 answers = 4 rows in the table.
        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id = ?", Integer.class, "kiran-1");
        assertThat(rows).isEqualTo(4);

        // A "restarted" app has a brand-new ChatMemory object. It finds the history because it reads the
        // same table, not a HashMap in the old JVM's RAM.
        ChatMemory afterRestart = MessageWindowChatMemory.builder().chatMemoryRepository(repository).build();
        assertThat(afterRestart.get("kiran-1"))
                .extracting(Message::getText)
                .contains("My name is Kiran", "I work on JBoss");
    }

    @Test
    void onlyTheLastTwentyMessagesAreKept() {
        // 12 questions + 12 answers = 24 messages, but the window is 20.
        for (int i = 1; i <= 12; i++) {
            controller.chat("long-1", "question " + i);
        }

        List<Message> kept = repository.findByConversationId("long-1");
        assertThat(kept).hasSize(ChatMemoryConfig.MAX_MESSAGES);
        // The two oldest turns ("question 1", "question 2" and their answers) were dropped.
        assertThat(kept).extracting(Message::getText).doesNotContain("question 1", "question 2");
        assertThat(kept.get(0).getText()).isEqualTo("question 3");
    }

    private static void printPrompt(String title, List<Message> messages) {
        System.out.println("---- what Spring AI sent to the model (" + title + ") ----");
        messages.forEach(m -> System.out.println("[" + m.getMessageType() + "] " + m.getText()));
    }
}

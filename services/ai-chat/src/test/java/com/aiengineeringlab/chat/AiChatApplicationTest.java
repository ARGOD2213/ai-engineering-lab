package com.aiengineeringlab.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * Boots the real application context, with Spring AI's own auto-configuration, but with the Gemini model switched
 * off and a stand-in ChatModel in its place. Proves the wiring the slice tests can't: all three controllers start,
 * the prompt files are found on the classpath, and the auto-configured ChatClient.Builder is a fresh instance per
 * injection point (so PromptController's defaultSystem does not leak into the other controllers).
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.ai.model.chat=none",
        "spring.ai.model.embedding.text=none"
})
class AiChatApplicationTest {

    static class StandInModel implements ChatModel {
        Prompt lastPrompt;

        @Override
        public ChatResponse call(Prompt prompt) {
            this.lastPrompt = prompt;
            return new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))));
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
    ApplicationContext context;

    @Autowired
    StandInModel model;

    @Test
    void contextStartsWithoutAnApiKeyAndWiresEveryController() {
        assertThat(context.getBean(ChatController.class)).isNotNull();
        assertThat(context.getBean(PromptController.class)).isNotNull();
        assertThat(context.getBean(LeaveController.class)).isNotNull();
    }

    @Test
    void theAutoConfiguredBuilderIsAFreshInstancePerInjection() {
        assertThat(context.getBean(ChatClient.Builder.class)).isNotSameAs(context.getBean(ChatClient.Builder.class));

        context.getBean(PromptController.class).explain("tokens", "beginner");
        assertThat(model.lastPrompt.getInstructions().get(0).getMessageType()).isEqualTo(MessageType.SYSTEM);

        context.getBean(ChatController.class).chat("hello");
        assertThat(model.lastPrompt.getInstructions())
                .noneMatch(m -> m.getMessageType() == MessageType.SYSTEM);
    }
}

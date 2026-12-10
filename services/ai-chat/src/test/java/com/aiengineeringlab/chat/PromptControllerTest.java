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
import org.springframework.core.io.ClassPathResource;

/**
 * Runs without Gemini: a stand-in ChatModel records the prompt Spring AI builds
 * and answers with a fixed line. This shows exactly what would be sent to Gemini.
 */
class PromptControllerTest {

    static class RecordingModel implements ChatModel {
        Prompt lastPrompt;

        @Override
        public ChatResponse call(Prompt prompt) {
            this.lastPrompt = prompt;
            return new ChatResponse(List.of(new Generation(new AssistantMessage("stub answer"))));
        }
    }

    @Test
    void sendsSystemPromptAndFilledTemplate() {
        RecordingModel model = new RecordingModel();
        PromptController controller = new PromptController(
                ChatClient.builder(model),
                new ClassPathResource("prompts/tutor-system.st"),
                new ClassPathResource("prompts/explain.st"));

        String answer = controller.explain("embeddings", "beginner");

        assertThat(answer).isEqualTo("stub answer");
        var messages = model.lastPrompt.getInstructions();
        System.out.println("---- what Spring AI sent to the model ----");
        messages.forEach(m -> System.out.println("[" + m.getMessageType() + "] " + m.getText()));

        assertThat(messages.get(0).getMessageType()).isEqualTo(MessageType.SYSTEM);
        assertThat(messages.get(0).getText()).contains("patient tutor");
        assertThat(messages.get(1).getMessageType()).isEqualTo(MessageType.USER);
        assertThat(messages.get(1).getText())
                .contains("Explain embeddings to a beginner Java developer")
                .doesNotContain("{topic}");
    }
}

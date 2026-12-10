package com.aiengineeringlab.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;

/**
 * Runs without Gemini. The stand-in model answers with the JSON a real model would send,
 * so we can see both halves: what Spring AI adds to the prompt, and how it maps the reply.
 */
class LeaveControllerTest {

    static class JsonModel implements ChatModel {
        Prompt lastPrompt;

        @Override
        public ChatResponse call(Prompt prompt) {
            this.lastPrompt = prompt;
            String json = """
                    {"employeeName":"Ravi","leaveType":"SICK","fromDate":"2026-12-12",
                     "toDate":"2026-12-13","days":2,"reason":"fever"}
                    """;
            return new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
        }
    }

    @Test
    void turnsFreeTextIntoLeaveRequest() {
        JsonModel model = new JsonModel();
        LeaveController controller = new LeaveController(
                ChatClient.builder(model), new ClassPathResource("prompts/leave-system.st"));

        LeaveRequest leave = controller.parse(
                "Hi, this is Ravi. I have fever, need leave tomorrow and day after.");

        System.out.println("---- what Spring AI sent to the model ----");
        model.lastPrompt.getInstructions().forEach(
                m -> System.out.println("[" + m.getMessageType() + "] " + m.getText()));
        System.out.println("---- what came back as a Java object ----");
        System.out.println(leave);

        // Spring AI added the JSON format rules to the prompt for us
        String sent = model.lastPrompt.getContents();
        assertThat(sent).contains("JSON").contains("employeeName");
        assertThat(sent).doesNotContain("{today}");

        assertThat(leave.employeeName()).isEqualTo("Ravi");
        assertThat(leave.leaveType()).isEqualTo(LeaveRequest.LeaveType.SICK);
        assertThat(leave.fromDate()).isEqualTo(LocalDate.of(2026, 12, 12));
        assertThat(leave.days()).isEqualTo(2);
    }
}

package com.aiengineeringlab.chat;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

/**
 * Day 8: the model asks for a tool, Spring AI runs our Java method and sends the result back.
 * Runs with a stand-in model (no key, no network). Each test prints the conversation so you can follow it.
 */
class ToolChatControllerTest {

    private final ToolScriptModel model = new ToolScriptModel();
    private final ToolChatController controller = new ToolChatController(ChatClient.builder(model));

    @Test
    void bothToolsAreOnTheMenuSentToTheModel() {
        controller.chat("What is the time on the server?");

        assertThat(model.toolMenu()).containsExactlyInAnyOrder("getServerTime", "getWeather");
    }

    @Test
    void modelAsksForTheTimeAndSpringAiRunsOurMethod() {
        model.asksFor("getServerTime", "{}");

        String answer = controller.chat("What is the time on the server?");
        model.printConversation("Day 8: server time");

        // Two model calls inside one .call(): the request for the tool, then the final answer.
        assertThat(model.calls()).isEqualTo(2);
        assertThat(model.toolResultSentBack()).contains("IST");
        assertThat(answer).startsWith("Model saw: ").contains("IST");
    }

    @Test
    void modelPassesTheCityAndOurMethodReceivesIt() {
        model.asksFor("getWeather", "{\"city\":\"Hyderabad\"}");

        controller.chat("What is the weather in Hyderabad?");
        model.printConversation("Day 8: weather");

        assertThat(model.toolResultSentBack()).contains("Hyderabad: 28 C");
    }

    @Test
    void noToolNeededMeansOneModelCall() {
        String answer = controller.chat("What is 2 plus 2?");

        assertThat(model.calls()).isEqualTo(1);
        assertThat(answer).isEqualTo("Model answered without a tool");
    }
}

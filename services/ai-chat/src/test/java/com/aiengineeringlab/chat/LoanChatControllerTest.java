package com.aiengineeringlab.chat;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.core.io.ClassPathResource;

/**
 * Day 9: a tool with an input, backed by the fake H2 loan table, in its three outcomes:
 * found, not found (a normal answer) and bad input (the tool throws, the model sees only the message).
 */
class LoanChatControllerTest {

    private final ToolScriptModel model = new ToolScriptModel();
    private final LoanChatController controller = new LoanChatController(
            ChatClient.builder(model),
            new LoanTools(new LoanRepository()),
            new ClassPathResource("prompts/loan-system.st"));

    @Test
    void theModelIsToldWhatInputTheToolTakes() {
        controller.chat("What is the status of loan L-1001?");

        String schema = model.inputSchemaOf("getLoanStatus");
        System.out.println("---- Day 9: input schema the model sees for getLoanStatus ----\n" + schema);

        // Built by Spring AI from the method parameter and its @ToolParam description.
        assertThat(schema).contains("\"loanId\"").contains("for example L-1001").contains("\"required\"");
    }

    @Test
    void foundLoanFactsGoBackToTheModel() {
        model.asksFor("getLoanStatus", "{\"loanId\":\"L-1001\"}");

        String answer = controller.chat("What is the status of loan L-1001?");
        model.printConversation("Day 9: found");

        assertThat(model.prompts.get(0).getInstructions().get(0).getMessageType()).isEqualTo(MessageType.SYSTEM);
        assertThat(model.toolResultSentBack())
                .contains("Lakshmi SHG, Eluru")
                .contains("outstanding 12000.00")
                .contains("status ACTIVE");
        assertThat(answer).contains("Lakshmi SHG");
    }

    @Test
    void unknownLoanGivesACleanNotFoundLineNotAnError() {
        model.asksFor("getLoanStatus", "{\"loanId\":\"L-9999\"}");

        String answer = controller.chat("What is the status of loan L-9999?");
        model.printConversation("Day 9: not found");

        // A returned String is turned into JSON, so it reaches the model inside quotes: "NOT_FOUND: ..."
        assertThat(model.toolResultSentBack()).startsWith("\"NOT_FOUND: there is no loan with id L-9999");
        assertThat(answer).contains("NOT_FOUND");
    }

    @Test
    void badIdMakesTheToolThrowAndTheModelSeesOnlyTheMessage() {
        model.asksFor("getLoanStatus", "{\"loanId\":\"1234\"}");

        // No exception reaches the controller: Spring AI catches it inside the tool step.
        String answer = controller.chat("Check loan 1234 please");
        model.printConversation("Day 9: bad id, tool threw");

        assertThat(model.toolResultSentBack())
                .isEqualTo("Loan id '1234' is not valid. A loan id looks like L-1001.")
                .doesNotContain("IllegalArgumentException")
                .doesNotContain("at com.");
        assertThat(model.calls()).isEqualTo(2);
        assertThat(answer).contains("not valid");
    }
}

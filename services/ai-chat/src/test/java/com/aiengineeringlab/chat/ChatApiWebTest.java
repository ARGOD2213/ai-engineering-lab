package com.aiengineeringlab.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Scope;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP layer of all endpoints, with a stand-in ChatModel instead of Gemini
 * (no API key, no network, no cost).
 *
 * Covers what the plain controller tests cannot: request parameter binding, 400 for bad
 * input before any model call, JSON rendering of the structured output, and 502 problem
 * responses when the model call fails.
 */
@WebMvcTest
@Import(ChatApiWebTest.StandInModelConfiguration.class)
class ChatApiWebTest {

    /** Answers with whatever the current test sets in {@link #responder}. */
    static class StandInModel implements ChatModel {
        Function<Prompt, String> responder = prompt -> "stub answer";
        Prompt lastPrompt;
        int calls;

        @Override
        public ChatResponse call(Prompt prompt) {
            this.lastPrompt = prompt;
            this.calls++;
            return new ChatResponse(List.of(new Generation(new AssistantMessage(responder.apply(prompt)))));
        }
    }

    @TestConfiguration
    static class StandInModelConfiguration {
        @Bean
        StandInModel standInModel() {
            return new StandInModel();
        }

        // Prototype, like Spring AI's own auto-configured builder: every controller gets a fresh
        // builder, so PromptController's defaultSystem(...) does not leak into the other clients.
        @Bean
        @Scope("prototype")
        ChatClient.Builder chatClientBuilder(StandInModel model) {
            return ChatClient.builder(model);
        }

        // LoanChatController needs the loan tool; it brings its own small H2 database.
        @Bean
        LoanTools loanTools() {
            return new LoanTools(new LoanRepository());
        }

        // MemoryChatController needs a ChatMemory. The HTTP tests keep it in RAM; the real PostgreSQL
        // storage is tested in MemoryChatIntegrationTest.
        @Bean
        @SuppressWarnings("deprecation")
        ChatMemory chatMemory() {
            return MessageWindowChatMemory.builder()
                    .chatMemoryRepository(new InMemoryChatMemoryRepository())
                    .build();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    StandInModel model;

    @BeforeEach
    void reset() {
        model.responder = prompt -> "stub answer";
        model.lastPrompt = null;
        model.calls = 0;
    }

    @Test
    void chatSendsTheQuestionAsUserMessageAndReturnsPlainText() throws Exception {
        model.responder = prompt -> "Embeddings turn text into numbers.";

        mvc.perform(get("/chat").param("q", "What is an embedding?"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string("Embeddings turn text into numbers."));

        var messages = model.lastPrompt.getInstructions();
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).getMessageType()).isEqualTo(MessageType.USER);
        assertThat(messages.get(0).getText()).isEqualTo("What is an embedding?");
    }

    @Test
    void chatHasNoSystemPromptEvenThoughPromptControllerSetsOne() throws Exception {
        mvc.perform(get("/chat").param("q", "hi")).andExpect(status().isOk());

        assertThat(model.lastPrompt.getInstructions())
                .noneMatch(m -> m.getMessageType() == MessageType.SYSTEM);
    }

    @Test
    void blankQuestionIsRejectedBeforeCallingTheModel() throws Exception {
        mvc.perform(get("/chat").param("q", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("q must not be blank"));

        assertThat(model.calls).isZero();
    }

    @Test
    void missingQuestionIsBadRequest() throws Exception {
        mvc.perform(get("/chat"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(model.calls).isZero();
    }

    @Test
    void oversizedQuestionIsRejectedBeforeCallingTheModel() throws Exception {
        mvc.perform(get("/chat").param("q", "a".repeat(UserInput.MAX_CHARS + 1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("q must be at most 2000 characters"));

        assertThat(model.calls).isZero();
    }

    @Test
    void explainUsesBeginnerLevelByDefault() throws Exception {
        mvc.perform(get("/explain").param("topic", "vector databases"))
                .andExpect(status().isOk())
                .andExpect(content().string("stub answer"));

        var messages = model.lastPrompt.getInstructions();
        assertThat(messages.get(0).getMessageType()).isEqualTo(MessageType.SYSTEM);
        assertThat(messages.get(1).getText())
                .contains("Explain vector databases to a beginner Java developer");
    }

    @Test
    void leaveReturnsTheStructuredRecordAsJson() throws Exception {
        model.responder = prompt -> """
                {"employeeName":"Ravi","leaveType":"SICK","fromDate":"2026-12-16",
                 "toDate":"2026-12-17","days":2,"reason":"fever"}
                """;

        mvc.perform(get("/leave").param("text", "This is Ravi, fever, need leave tomorrow and day after."))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.employeeName").value("Ravi"))
                .andExpect(jsonPath("$.leaveType").value("SICK"))
                .andExpect(jsonPath("$.fromDate").value("2026-12-16"))
                .andExpect(jsonPath("$.toDate").value("2026-12-17"))
                .andExpect(jsonPath("$.days").value(2));
    }

    @Test
    void leaveAnswersBadGatewayWhenTheModelReplyIsNotTheExpectedJson() throws Exception {
        model.responder = prompt -> "Sorry, I cannot help with that.";

        mvc.perform(get("/leave").param("text", "need leave"))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("AI model call failed"));
    }

    @Test
    void modelFailureIsBadGatewayAndDoesNotLeakTheProviderError() throws Exception {
        model.responder = prompt -> {
            throw new IllegalStateException("401 from provider: invalid key AIza-secret");
        };

        mvc.perform(get("/chat").param("q", "hello"))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("AIza-secret"))));
    }

    @Test
    void memoryChatSendsTheEarlierTurnOfTheSameConversation() throws Exception {
        mvc.perform(get("/memory-chat").param("conversationId", "web-1").param("q", "My name is Ravi"))
                .andExpect(status().isOk());
        mvc.perform(get("/memory-chat").param("conversationId", "web-1").param("q", "What is my name?"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));

        assertThat(model.lastPrompt.getInstructions())
                .extracting(m -> m.getText())
                .containsExactly("My name is Ravi", "stub answer", "What is my name?");
    }

    @Test
    void memoryChatNeedsAConversationIdAndChecksItBeforeCallingTheModel() throws Exception {
        mvc.perform(get("/memory-chat").param("q", "hi"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/memory-chat").param("conversationId", "   ").param("q", "hi"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("conversationId must not be blank"));
        mvc.perform(get("/memory-chat").param("conversationId", "x".repeat(37)).param("q", "hi"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("conversationId must be at most 36 characters"));

        assertThat(model.calls).isZero();
    }

    @Test
    void toolEndpointsCheckTheQuestionBeforeCallingTheModel() throws Exception {
        mvc.perform(get("/tool-chat").param("q", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("q must not be blank"));
        mvc.perform(get("/loan-chat").param("q", ""))
                .andExpect(status().isBadRequest());

        assertThat(model.calls).isZero();
    }

    @Test
    void toolEndpointsReturnPlainText() throws Exception {
        mvc.perform(get("/tool-chat").param("q", "hello"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
        mvc.perform(get("/loan-chat").param("q", "hello"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN));
    }
}

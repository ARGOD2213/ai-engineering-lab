package com.lab.leavebot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Runs the real controller + real memory advisor, but with a fake model instead of Ollama.
 * Proves: with "remember" ON, the 2nd question is sent together with the 1st question and answer.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ChatMemoryFlowTests {

    static final List<Prompt> SEEN = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class FakeModelConfig {
        @Bean
        @Primary
        ChatModel fakeChatModel() {
            return new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    SEEN.add(prompt);
                    return new ChatResponse(List.of(new Generation(new AssistantMessage("fake answer " + SEEN.size()))));
                }
            };
        }
    }

    @Autowired
    MockMvc mvc;

    @Test
    void memoryOnSendsHistoryAndMemoryOffDoesNot() throws Exception {
        MockHttpSession tab1 = new MockHttpSession();
        String q1 = "{\"question\":\"I have 1 year service. Eligible?\",\"temperature\":0.0,\"useDocs\":true,\"remember\":true}";
        String q2 = "{\"question\":\"How many more months?\",\"temperature\":0.0,\"useDocs\":true,\"remember\":true}";

        mvc.perform(post("/api/chat").session(tab1).contentType(MediaType.APPLICATION_JSON).content(q1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").isEmpty())
                .andExpect(jsonPath("$.answer").value("fake answer 1"));

        mvc.perform(post("/api/chat").session(tab1).contentType(MediaType.APPLICATION_JSON).content(q2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").isEmpty());

        // The 2nd prompt must contain the 1st question and the 1st answer (that is the whole point of memory).
        String secondPrompt = SEEN.get(1).getContents();
        assertThat(secondPrompt).contains("I have 1 year service").contains("fake answer 1").contains("How many more months");

        // Memory panel shows 2 questions + 2 answers.
        mvc.perform(get("/api/memory").session(tab1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(4));

        // A different tab (new session) with memory OFF remembers nothing.
        MockHttpSession tab2 = new MockHttpSession();
        String q3 = "{\"question\":\"How many more months?\",\"temperature\":0.0,\"useDocs\":true,\"remember\":false}";
        mvc.perform(post("/api/chat").session(tab2).contentType(MediaType.APPLICATION_JSON).content(q3))
                .andExpect(status().isOk());
        mvc.perform(get("/api/memory").session(tab2))
                .andExpect(jsonPath("$.messages.length()").value(0));

        // New chat clears tab 1.
        mvc.perform(post("/api/reset").session(tab1)).andExpect(status().isOk());
        mvc.perform(get("/api/memory").session(tab1))
                .andExpect(jsonPath("$.messages.length()").value(0));
    }
}

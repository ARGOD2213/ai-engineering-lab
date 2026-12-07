package com.lab.leavebot;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpSession;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ChatController {

    private static final String SYSTEM_NO_DOCS = """
            You are an HR assistant for employees of SERP, Andhra Pradesh.
            Answer the employee's question clearly in 3 to 5 sentences.
            """;

    private static final String DEFAULT_INSTRUCTIONS = """
            You are an HR assistant for employees of SERP, Andhra Pradesh.
            Answer ONLY using the rules given below. Mention the rule number you used.
            If the rules do not answer the question, reply exactly: Please contact HR.""";

    private final ChatClient chatClient;
    private final DocumentStore documents;
    private final ChatMemory chatMemory;
    private final MessageChatMemoryAdvisor memoryAdvisor;
    private final String defaultModel;

    public ChatController(ChatClient.Builder builder,
                          DocumentStore documents,
                          ChatMemory chatMemory,
                          MessageChatMemoryAdvisor memoryAdvisor,
                          @Value("${spring.ai.ollama.chat.options.model}") String defaultModel) {
        this.chatClient = builder.build();
        this.documents = documents;
        this.chatMemory = chatMemory;
        this.memoryAdvisor = memoryAdvisor;
        this.defaultModel = defaultModel;
    }

    /** What the chat page sends. */
    public record ChatRequest(String question, Double temperature, Boolean useDocs, String model,
                              String instructions, Boolean remember) {
    }

    /** What we send back to the chat page. */
    public record ChatReply(String answer, String model, double temperature, boolean useDocs, boolean remember,
                            String conversationId, Integer promptTokens, Integer answerTokens, long millis, String error) {
    }

    /** One remembered message, for the Memory panel on the page. */
    public record MemoryLine(String role, String text) {
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        return Map.of("defaultModel", defaultModel, "documents", documents.fileNames(),
                "defaultInstructions", DEFAULT_INSTRUCTIONS);
    }

    @PostMapping("/chat")
    public ChatReply chat(@RequestBody ChatRequest req, HttpSession session) {
        String question = req.question() == null ? "" : req.question().trim();
        double temperature = req.temperature() == null ? 0.7 : req.temperature();
        boolean useDocs = Boolean.TRUE.equals(req.useDocs());
        boolean remember = Boolean.TRUE.equals(req.remember());
        String model = (req.model() == null || req.model().isBlank()) ? defaultModel : req.model().trim();

        // The JSESSIONID cookie gives every browser tab its own id. We use it as the conversation id.
        String conversationId = session.getId();

        // Instructions typed on the page win; if the box is empty we use the default for the mode.
        boolean custom = req.instructions() != null && !req.instructions().isBlank();
        String systemPrompt;
        if (useDocs) {
            String instructions = custom ? req.instructions().trim() : DEFAULT_INSTRUCTIONS;
            systemPrompt = instructions + "\n\nRULES:\n" + documents.allText();
        } else {
            systemPrompt = custom ? req.instructions().trim() : SYSTEM_NO_DOCS;
        }

        long start = System.currentTimeMillis();
        try {
            ChatClient.ChatClientRequestSpec spec = chatClient.prompt()
                    .system(systemPrompt)
                    .user(question)
                    .options(ChatOptions.builder().model(model).temperature(temperature).build());

            if (remember) {
                // The advisor loads old messages for this id before the call, and saves the new ones after it.
                spec = spec.advisors(memoryAdvisor)
                        .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId));
            }

            ChatResponse response = spec.call().chatResponse();

            long millis = System.currentTimeMillis() - start;
            String answer = response.getResult().getOutput().getText();
            Usage usage = response.getMetadata().getUsage();
            Integer promptTokens = usage == null ? null : usage.getPromptTokens();
            Integer answerTokens = usage == null ? null : usage.getCompletionTokens();

            System.out.println("[CHAT] model=" + model + " temp=" + temperature + " docs=" + useDocs
                    + " remember=" + remember + " session=" + shortId(conversationId)
                    + " memorySize=" + chatMemory.get(conversationId).size()
                    + " promptTokens=" + promptTokens + " answerTokens=" + answerTokens
                    + " time=" + millis + "ms q=" + question);

            return new ChatReply(answer, model, temperature, useDocs, remember, shortId(conversationId),
                    promptTokens, answerTokens, millis, null);
        } catch (Exception e) {
            long millis = System.currentTimeMillis() - start;
            System.out.println("[CHAT-ERROR] model=" + model + " " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return new ChatReply(null, model, temperature, useDocs, remember, shortId(conversationId), null, null, millis,
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** What is remembered for this browser tab right now. */
    @GetMapping("/memory")
    public Map<String, Object> memory(HttpSession session) {
        String conversationId = session.getId();
        List<Message> messages = chatMemory.get(conversationId);
        List<MemoryLine> lines = messages.stream()
                .map(m -> new MemoryLine(m.getMessageType().name().toLowerCase(), m.getText()))
                .toList();
        return Map.of("conversationId", shortId(conversationId), "messages", lines);
    }

    /** New chat: forget everything for this browser tab. */
    @PostMapping("/reset")
    public Map<String, Object> reset(HttpSession session) {
        String conversationId = session.getId();
        chatMemory.clear(conversationId);
        System.out.println("[MEMORY] cleared session=" + shortId(conversationId));
        return Map.of("conversationId", shortId(conversationId), "cleared", true);
    }

    private static String shortId(String id) {
        return id == null ? "-" : id.substring(0, Math.min(8, id.length()));
    }
}

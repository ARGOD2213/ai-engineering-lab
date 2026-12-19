package com.aiengineeringlab.chat;

import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;

/**
 * Stand-in model for the tool tests (Day 8 and 9). It plays the model's part of the tool calling conversation:
 *
 *   call 1: replies "please call {toolName} with {toolArguments}"   (if a tool name was set)
 *   call 2: sees the tool result Spring AI sent back and answers "Model saw: <tool result>"
 *
 * It records every prompt, so a test can look at the tool menu (call 1) and the tool result (call 2).
 */
class ToolScriptModel implements ChatModel {

    final List<Prompt> prompts = new ArrayList<>();
    String toolName;          // null = answer directly, no tool
    String toolArguments = "{}";

    ToolScriptModel asksFor(String toolName, String toolArgumentsJson) {
        this.toolName = toolName;
        this.toolArguments = toolArgumentsJson;
        return this;
    }

    /** Tells ChatClient this model understands tools, like the real Gemini options do. */
    @Override
    public ChatOptions getOptions() {
        return ToolCallingChatOptions.builder().build();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        boolean firstCall = prompts.size() == 1;

        if (firstCall && toolName != null) {
            AssistantMessage.ToolCall toolCall =
                    new AssistantMessage.ToolCall("call-1", "function", toolName, toolArguments);
            AssistantMessage askForTool = AssistantMessage.builder().content("").toolCalls(List.of(toolCall)).build();
            return new ChatResponse(List.of(new Generation(askForTool)));
        }

        String toolResult = lastToolResult(prompt);
        String answer = toolResult == null ? "Model answered without a tool" : "Model saw: " + toolResult;
        return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
    }

    // ---- helpers the tests use ----

    int calls() {
        return prompts.size();
    }

    /** Names of the tools on the menu Spring AI sent with the first call. */
    List<String> toolMenu() {
        return menu().stream().map(callback -> callback.getToolDefinition().name()).toList();
    }

    /** The JSON schema of one tool's inputs, as the model sees it. */
    String inputSchemaOf(String name) {
        return menu().stream()
                .filter(callback -> callback.getToolDefinition().name().equals(name))
                .findFirst()
                .orElseThrow()
                .getToolDefinition()
                .inputSchema();
    }

    /** The text Spring AI sent back to the model as the tool's result (second call). */
    String toolResultSentBack() {
        return lastToolResult(prompts.get(prompts.size() - 1));
    }

    void printConversation(String title) {
        System.out.println("---- " + title + " ----");
        System.out.println("tool menu: " + toolMenu());
        Prompt last = prompts.get(prompts.size() - 1);
        for (Message message : last.getInstructions()) {
            System.out.println("[" + message.getMessageType() + "] " + describe(message));
        }
    }

    private List<ToolCallback> menu() {
        ToolCallingChatOptions options = (ToolCallingChatOptions) prompts.get(0).getOptions();
        return options.getToolCallbacks();
    }

    private static String lastToolResult(Prompt prompt) {
        List<Message> messages = prompt.getInstructions();
        Message last = messages.get(messages.size() - 1);
        if (last instanceof ToolResponseMessage toolResponse) {
            return toolResponse.getResponses().get(0).responseData();
        }
        return null;
    }

    private static String describe(Message message) {
        if (message instanceof AssistantMessage assistant && assistant.hasToolCalls()) {
            AssistantMessage.ToolCall call = assistant.getToolCalls().get(0);
            return "please call " + call.name() + " with " + call.arguments();
        }
        if (message instanceof ToolResponseMessage toolResponse) {
            return toolResponse.getResponses().get(0).name() + " returned: "
                    + toolResponse.getResponses().get(0).responseData();
        }
        return message.getText();
    }
}

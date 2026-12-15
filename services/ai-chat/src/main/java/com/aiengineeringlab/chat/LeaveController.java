package com.aiengineeringlab.chat;

import java.time.LocalDate;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Day 4: structured output.
 *
 * .content()            -> the reply as a plain String (Day 2, Day 3)
 * .entity(X.class)      -> the reply as a Java object of type X (today)
 *
 * Try in Chrome:
 * /leave?text=Hi, this is Ravi. I have fever, need leave tomorrow and day after.
 */
@RestController
public class LeaveController {

    private final ChatClient chatClient;
    private final Resource leaveSystem;

    public LeaveController(ChatClient.Builder builder,
                           @Value("classpath:prompts/leave-system.st") Resource leaveSystem) {
        this.chatClient = builder.build();
        this.leaveSystem = leaveSystem;
    }

    @GetMapping("/leave")
    public LeaveRequest parse(@RequestParam String text) {
        // Step 1: validate the free text (400 if blank or longer than 2000 characters).
        String leaveText = UserInput.require(text, "text");

        // Step 2: the model cannot know today's date, but it must turn "tomorrow" into a real date.
        // So we pass it in: leave-system.st contains {today}, filled here on every request.
        String today = LocalDate.now().toString();

        // Step 3: call the model and ask for a LeaveRequest instead of a String.
        // .entity(...) adds "reply with JSON matching this schema" to the prompt, then parses the
        // JSON reply into the record. If the reply is not valid JSON, it throws and
        // AiCallErrorHandler answers 502.
        LeaveRequest leave = chatClient.prompt()
                .system(systemMessage -> systemMessage
                        .text(leaveSystem)
                        .param("today", today))
                .user(leaveText)
                .call()
                .entity(LeaveRequest.class);

        return leave;
    }
}

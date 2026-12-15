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
        return chatClient.prompt()
                .system(s -> s.text(leaveSystem).param("today", LocalDate.now().toString()))
                .user(UserInput.require(text, "text"))
                .call()
                .entity(LeaveRequest.class);   // JSON reply -> LeaveRequest record
    }
}

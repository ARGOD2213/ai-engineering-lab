package com.lab.leavebot;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Starts the whole Spring context once (no Ollama needed: nothing calls the model at startup).
 * If a bean is wired wrongly, this test fails in CI before you ever run the app.
 */
@SpringBootTest
class LeaveBotApplicationTests {

    @Test
    void contextLoads() {
    }
}

package com.aiengineeringlab.chat;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Checks text before it is sent to the model.
 *
 * A blank prompt is a wasted (and billed) model call, and a huge one costs more tokens than
 * this learning service should ever spend. Both are rejected with 400 before Gemini is called.
 */
final class UserInput {

    static final int MAX_CHARS = 2000;

    private UserInput() {
    }

    static String require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " must not be blank");
        }
        if (value.length() > MAX_CHARS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    name + " must be at most " + MAX_CHARS + " characters");
        }
        return value.strip();
    }
}

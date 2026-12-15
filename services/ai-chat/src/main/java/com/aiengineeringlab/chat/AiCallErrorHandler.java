package com.aiengineeringlab.chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns errors into RFC 9457 problem responses (application/problem+json).
 *
 * - Bad input (missing or blank parameter): 400, handled by the Spring MVC base class.
 * - Anything else thrown while calling the model (Gemini down, quota exceeded, wrong key,
 *   a reply that is not the JSON .entity() expected): 502 Bad Gateway, because the fault is
 *   in the upstream model call, not in the client's request. The real cause is logged; the
 *   response never echoes it, so provider error text (which can include request details)
 *   does not leak to the caller.
 */
@RestControllerAdvice
class AiCallErrorHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AiCallErrorHandler.class);

    // Why a 400 does not end up here as a 502: UserInput throws ResponseStatusException, and the
    // base class ResponseEntityExceptionHandler already has a more specific handler for it.
    // Spring always picks the most specific matching handler, so only the remaining
    // RuntimeExceptions (the model call failures) reach this method.
    @ExceptionHandler(RuntimeException.class)
    ProblemDetail modelCallFailed(RuntimeException ex) {
        // Log the real cause for us, but never send it to the caller (it can contain key or request details).
        log.warn("AI model call failed: {}", ex.toString());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY,
                "The AI model could not produce an answer. Try again later.");
        problem.setTitle("AI model call failed");
        return problem;
    }
}

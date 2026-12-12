package com.springdocs.rag.generation;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 *   POST <a href="http://localhost:8080/api/ask">...</a>
 *   Content-Type: application/json
 *   {"question": "How do I configure a custom DataSource?"}
 */
@RestController
@RequestMapping("/api")
public class AskController {

    private static final int MAX_QUESTION_LENGTH = 1_000;

    private final AnswerService answerService;

    public AskController(AnswerService answerService) {
        this.answerService = answerService;
    }

    public record AskRequest(String question) {
    }

    @PostMapping("/ask")
    public AskResponse ask(@RequestBody AskRequest request) {
        String question = request.question() == null ? "" : request.question().strip();
        if (question.isEmpty()) {
            throw new IllegalArgumentException("question must not be empty");
        }
        if (question.length() > MAX_QUESTION_LENGTH) {
            throw new IllegalArgumentException("question is too long (max " + MAX_QUESTION_LENGTH + " characters)");
        }
        return answerService.ask(question);
    }

    /** Bad input -> 400 with a readable message, instead of a 500 stack trace. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }
}

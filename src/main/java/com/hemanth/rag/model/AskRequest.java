package com.hemanth.rag.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Incoming request payload for asking a question against indexed documents.
 */
public record AskRequest(
        @NotBlank(message = "Question must not be blank")
        @Size(max = 2000, message = "Question must be at most 2000 characters")
        String question,

        Integer topK,

        Double minScore,

        Double hybridWeight
) {
    /**
     * Backward-compatible single-argument constructor.
     */
    public AskRequest(String question) {
        this(question, null, null, null);
    }
}

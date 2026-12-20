package com.hemanth.rag.model;

import java.util.List;

/**
 * Response payload returned after answering a user question.
 */
public record AskResponse(
        String answer,
        List<SourceReference> sources,
        int retrievedChunkCount,
        RagMetrics metrics
) {
    /**
     * Backward-compatible 3-argument constructor.
     */
    public AskResponse(String answer, List<SourceReference> sources, int retrievedChunkCount) {
        this(answer, sources, retrievedChunkCount, null);
    }
}

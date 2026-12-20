package com.hemanth.rag.model;

/**
 * Performance and observability metrics for a RAG question-answering execution.
 */
public record RagMetrics(
        long retrievalLatencyMs,
        long generationLatencyMs,
        long totalLatencyMs,
        int retrievedChunkCount,
        Double topSimilarityScore,
        String retrievalStrategy
) {}


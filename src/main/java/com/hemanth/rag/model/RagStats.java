package com.hemanth.rag.model;

/**
 * System and storage statistics for the RAG intelligence service.
 */
public record RagStats(
        int totalDocuments,
        int totalChunks,
        long storageSizeBytes,
        boolean persistenceEnabled,
        int embeddingCacheEntries,
        String chatModel,
        String embeddingModel,
        String activeStrategy
) {}


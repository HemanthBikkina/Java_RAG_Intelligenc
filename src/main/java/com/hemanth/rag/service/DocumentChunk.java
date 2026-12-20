package com.hemanth.rag.service;

/**
 * An individual chunk produced from a document with full metadata and enriched text.
 */
public record DocumentChunk(
        String chunkId,
        String sourceFileName,
        int chunkNumber,
        int totalChunks,
        Integer pageNumber,
        String section,
        String rawText,
        String enrichedText,
        int characterCount
) {}


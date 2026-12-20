package com.hemanth.rag.model;

/**
 * Metadata information about an indexed document in the vector store library.
 */
public record DocumentInfo(
        String fileName,
        String fileType,
        long fileSizeBytes,
        int characterCount,
        int chunkCount,
        int pageCount,
        String uploadedAt,
        String contentHash
) {}


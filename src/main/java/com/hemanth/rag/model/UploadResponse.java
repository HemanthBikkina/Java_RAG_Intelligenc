package com.hemanth.rag.model;

/**
 * Response payload returned after successfully uploading and indexing a document.
 */
public record UploadResponse(
        String fileName,
        int charactersExtracted,
        int chunksIndexed,
        int pageCount,
        String message
) {
    /**
     * Backward-compatible 4-argument constructor.
     */
    public UploadResponse(String fileName, int charactersExtracted, int chunksIndexed, String message) {
        this(fileName, charactersExtracted, chunksIndexed, 1, message);
    }
}

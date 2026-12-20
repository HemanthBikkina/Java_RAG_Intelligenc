package com.hemanth.rag.model;

/**
 * Represents a reference to a source document chunk that contributed to the generated answer.
 */
public record SourceReference(
        String fileName,
        String chunkId,
        int chunkNumber,
        Integer pageNumber,
        String section,
        Double similarityScore,
        String excerpt
) {
    /**
     * Backward-compatible constructor for 3-argument calls.
     */
    public SourceReference(String fileName, String chunkId, String excerpt) {
        this(fileName, chunkId, 1, null, null, null, excerpt);
    }
}

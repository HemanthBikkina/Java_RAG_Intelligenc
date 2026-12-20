package com.hemanth.rag.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Enhanced hierarchical text chunker with semantic boundary awareness and contextual enrichment.
 * Automatically enriches each chunk with a document, section, and page breadcrumb header to
 * maximize retrieval precision and semantic embedding relevance.
 */
@Component
public class TextChunker {

    private static final int DEFAULT_CHUNK_SIZE = 3000;
    private static final int DEFAULT_OVERLAP = 300;

    private final int chunkSize;
    private final int overlap;

    public TextChunker() {
        this(DEFAULT_CHUNK_SIZE, DEFAULT_OVERLAP);
    }

    @Autowired
    public TextChunker(
            @Value("${rag.chunking.chunk-size:3000}") int chunkSize,
            @Value("${rag.chunking.overlap:300}") int overlap) {
        this.chunkSize = Math.max(300, chunkSize);
        this.overlap = Math.max(50, Math.min(overlap, chunkSize / 2));
    }

    /**
     * Backward-compatible character-based split for raw text.
     */
    public List<String> split(String source) {
        if (source == null || source.isBlank()) {
            return List.of();
        }

        List<DocumentChunk> chunks = chunkSection(
                "document",
                null,
                null,
                source,
                this.chunkSize,
                this.overlap
        );

        return chunks.stream().map(DocumentChunk::rawText).toList();
    }

    /**
     * Chunks an ExtractedDocument into semantically bounded, contextually enriched DocumentChunks.
     */
    public List<DocumentChunk> chunkDocument(ExtractedDocument doc) {
        if (doc == null || doc.sections() == null || doc.sections().isEmpty()) {
            return List.of();
        }

        List<DocumentChunk> allChunks = new ArrayList<>();
        int chunkSequence = 1;

        for (DocumentSection section : doc.sections()) {
            List<DocumentChunk> sectionChunks = chunkSection(
                    doc.fileName(),
                    section.title(),
                    section.pageNumber(),
                    section.content(),
                    this.chunkSize,
                    this.overlap
            );

            for (DocumentChunk chunk : sectionChunks) {
                // Update global chunk number across the entire document
                allChunks.add(new DocumentChunk(
                        chunk.chunkId(),
                        chunk.sourceFileName(),
                        chunkSequence++,
                        0, // filled below
                        chunk.pageNumber(),
                        chunk.section(),
                        chunk.rawText(),
                        chunk.enrichedText(),
                        chunk.characterCount()
                ));
            }
        }

        int total = allChunks.size();
        return allChunks.stream()
                .map(c -> new DocumentChunk(
                        c.chunkId(),
                        c.sourceFileName(),
                        c.chunkNumber(),
                        total,
                        c.pageNumber(),
                        c.section(),
                        c.rawText(),
                        c.enrichedText(),
                        c.characterCount()
                ))
                .toList();
    }

    private List<DocumentChunk> chunkSection(
            String fileName,
            String sectionTitle,
            Integer pageNumber,
            String content,
            int targetChunkSize,
            int overlapSize) {

        if (content == null || content.isBlank()) {
            return List.of();
        }

        String text = content.replace("\r\n", "\n").trim();
        List<DocumentChunk> chunks = new ArrayList<>();
        int start = 0;
        int sectionChunkIndex = 1;

        while (start < text.length()) {
            int end = Math.min(start + targetChunkSize, text.length());

            if (end < text.length()) {
                end = findOptimalBoundary(text, start, end, targetChunkSize);
            }

            String raw = text.substring(start, end).trim();
            if (!raw.isEmpty()) {
                String enriched = buildEnrichedText(fileName, sectionTitle, pageNumber, raw);
                chunks.add(new DocumentChunk(
                        UUID.randomUUID().toString(),
                        fileName,
                        sectionChunkIndex++,
                        0,
                        pageNumber,
                        sectionTitle,
                        raw,
                        enriched,
                        raw.length()
                ));
            }

            if (end >= text.length()) {
                break;
            }

            // Advance start with overlap, aligning to the next word boundary
            int nextStart = Math.max(end - overlapSize, start + 1);
            while (nextStart < end && !Character.isWhitespace(text.charAt(nextStart))) {
                nextStart++;
            }
            if (nextStart < text.length() && Character.isWhitespace(text.charAt(nextStart))) {
                nextStart++;
            }
            start = Math.max(nextStart, start + 1);
        }

        return chunks;
    }

    private int findOptimalBoundary(String text, int start, int end, int targetSize) {
        int halfWindow = start + (targetSize / 2);

        // 1. Try paragraph boundary
        int paragraph = text.lastIndexOf("\n\n", end);
        if (paragraph > halfWindow) {
            return paragraph;
        }

        // 2. Try sentence boundary (. / ? / !)
        for (int i = end - 1; i > halfWindow; i--) {
            char c = text.charAt(i);
            if ((c == '.' || c == '?' || c == '!') && i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1))) {
                return i + 1;
            }
        }

        // 3. Try line break
        int lineBreak = text.lastIndexOf("\n", end);
        if (lineBreak > halfWindow) {
            return lineBreak;
        }

        // 4. Try word boundary (space)
        int space = text.lastIndexOf(" ", end);
        if (space > start) {
            return space;
        }

        // Fallback: hard cut
        return end;
    }

    /**
     * Prepends context header (Anthropic Contextual Retrieval pattern) so dense vectors
     * retain document and section context.
     */
    private String buildEnrichedText(String fileName, String sectionTitle, Integer pageNumber, String rawText) {
        StringBuilder header = new StringBuilder("[Document: ").append(fileName);
        if (sectionTitle != null && !sectionTitle.isBlank() && !sectionTitle.equalsIgnoreCase("Introduction")
                && !sectionTitle.equalsIgnoreCase("General")) {
            header.append(" | Section: ").append(sectionTitle);
        }
        if (pageNumber != null) {
            header.append(" | Page: ").append(pageNumber);
        }
        header.append("]\n");
        return header + rawText;
    }
}

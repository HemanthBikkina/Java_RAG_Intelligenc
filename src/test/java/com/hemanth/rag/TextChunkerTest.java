package com.hemanth.rag;

import com.hemanth.rag.service.DocumentChunk;
import com.hemanth.rag.service.DocumentSection;
import com.hemanth.rag.service.ExtractedDocument;
import com.hemanth.rag.service.TextChunker;

import java.util.List;

public class TextChunkerTest {

    public static void runTests() {
        System.out.println("Running TextChunkerTest...");
        testSentenceBoundaryPreservation();
        testContextualBreadcrumbEnrichment();
        testEmptyAndSmallText();
        System.out.println("-> TextChunkerTest PASSED!");
    }

    private static void testSentenceBoundaryPreservation() {
        TextChunker chunker = new TextChunker(300, 50);
        String text = "First sentence is clear and concise. Second sentence explains retrieval-augmented generation. " +
                "Third sentence introduces dense embeddings and vector databases for efficient lookup.";

        List<String> chunks = chunker.split(text);
        if (chunks.isEmpty()) {
            throw new AssertionError("Chunks should not be empty");
        }
        for (String chunk : chunks) {
            if (chunk.isBlank()) {
                throw new AssertionError("Chunk should not be blank");
            }
        }
    }

    private static void testContextualBreadcrumbEnrichment() {
        TextChunker chunker = new TextChunker(400, 60);
        ExtractedDocument doc = new ExtractedDocument(
                "guide.pdf",
                "PDF",
                1024,
                500,
                2,
                "dummyhash",
                List.of(
                        new DocumentSection("Architecture", 1, "The vector database stores document embeddings for similarity search."),
                        new DocumentSection("Pipeline", 2, "The query stage converts natural language questions into embedding vectors.")
                )
        );

        List<DocumentChunk> chunks = chunker.chunkDocument(doc);
        if (chunks.size() != 2) {
            throw new AssertionError("Expected 2 chunks, got " + chunks.size());
        }

        DocumentChunk chunk1 = chunks.get(0);
        if (!chunk1.enrichedText().contains("[Document: guide.pdf | Section: Architecture | Page: 1]")) {
            throw new AssertionError("Chunk 1 enriched text missing expected breadcrumb: " + chunk1.enrichedText());
        }

        DocumentChunk chunk2 = chunks.get(1);
        if (!chunk2.enrichedText().contains("[Document: guide.pdf | Section: Pipeline | Page: 2]")) {
            throw new AssertionError("Chunk 2 enriched text missing expected breadcrumb: " + chunk2.enrichedText());
        }
    }

    private static void testEmptyAndSmallText() {
        TextChunker chunker = new TextChunker();
        List<String> emptyChunks = chunker.split("");
        if (!emptyChunks.isEmpty()) {
            throw new AssertionError("Empty text should produce 0 chunks");
        }

        List<String> nullChunks = chunker.split(null);
        if (!nullChunks.isEmpty()) {
            throw new AssertionError("Null text should produce 0 chunks");
        }
    }
}


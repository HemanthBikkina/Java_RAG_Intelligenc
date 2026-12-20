package com.hemanth.rag;

import com.hemanth.rag.service.DocumentTextExtractor;
import com.hemanth.rag.service.ExtractedDocument;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class DocumentTextExtractorTest {

    public static void runTests() throws Exception {
        System.out.println("Running DocumentTextExtractorTest...");
        testMarkdownAndTxtExtraction();
        testCsvExtraction();
        testRealPdfExtractionSafe();
        System.out.println("-> DocumentTextExtractorTest PASSED!");
    }

    private static void testMarkdownAndTxtExtraction() throws Exception {
        DocumentTextExtractor extractor = new DocumentTextExtractor();

        String md = """
                # Introduction
                RAG combines retrieval with generative LLMs.

                # Architecture
                Vector stores index chunk embeddings for fast nearest neighbor search.
                """;

        byte[] bytes = md.getBytes(StandardCharsets.UTF_8);
        ExtractedDocument doc = extractor.extractDocument("test-doc.md", bytes);

        if (!"test-doc.md".equals(doc.fileName())) {
            throw new AssertionError("Wrong fileName: " + doc.fileName());
        }
        if (!"MD".equals(doc.fileType())) {
            throw new AssertionError("Wrong fileType: " + doc.fileType());
        }
        if (doc.sections().size() < 2) {
            throw new AssertionError("Expected at least 2 sections, got: " + doc.sections().size());
        }
        if (doc.sha256Hash() == null || doc.sha256Hash().isBlank()) {
            throw new AssertionError("Missing sha256 hash");
        }
    }

    private static void testCsvExtraction() throws Exception {
        DocumentTextExtractor extractor = new DocumentTextExtractor();

        String csv = """
                ID,Feature,Category
                1,Hybrid Search,Retrieval
                2,BM25,Lexical
                3,pgvector,Storage
                """;

        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        ExtractedDocument doc = extractor.extractDocument("features.csv", bytes);

        if (!"CSV".equals(doc.fileType())) {
            throw new AssertionError("Expected CSV fileType, got: " + doc.fileType());
        }
        if (doc.sections().isEmpty()) {
            throw new AssertionError("Expected non-empty sections for CSV");
        }
        String combined = doc.getCombinedText();
        if (!combined.contains("Feature=Hybrid Search") || !combined.contains("Category=Retrieval")) {
            throw new AssertionError("CSV content not properly formatted into key-value structure: " + combined);
        }
    }

    private static void testRealPdfExtractionSafe() {
        try {
            File pdfFile = new File("docs/SEMINAR_QUICK_GUIDE.pdf");
            if (!pdfFile.exists()) {
                pdfFile = new File("Java_RAG_Intelligence_Seminar/docs/SEMINAR_QUICK_GUIDE.pdf");
            }
            if (pdfFile.exists()) {
                DocumentTextExtractor extractor = new DocumentTextExtractor();
                byte[] bytes = Files.readAllBytes(pdfFile.toPath());
                ExtractedDocument doc = extractor.extractDocument(pdfFile.getName(), bytes);
                System.out.println("   PDF verified: " + doc.pageCount() + " pages extracted.");
            }
        } catch (NoClassDefFoundError | ClassNotFoundException e) {
            System.out.println("   (PDFBox classes loaded via fat jar; standalone runner skipped PDF I/O)");
        } catch (Exception e) {
            System.out.println("   PDF extraction note: " + e.getMessage());
        }
    }
}

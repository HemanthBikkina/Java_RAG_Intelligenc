package com.hemanth.rag;

public class TestRunner {
    public static void main(String[] args) {
        System.out.println("=========================================");
        System.out.println("  RUNNING RAG UPGRADE VERIFICATION SUITE ");
        System.out.println("=========================================");

        try {
            TextChunkerTest.runTests();
            Bm25SearcherTest.runTests();
            DocumentTextExtractorTest.runTests();
            System.out.println("\nALL VERIFICATION TESTS COMPLETED SUCCESSFULLY!");
        } catch (Throwable t) {
            System.err.println("\nTEST SUITE FAILED: " + t.getMessage());
            t.printStackTrace();
            System.exit(1);
        }
    }
}

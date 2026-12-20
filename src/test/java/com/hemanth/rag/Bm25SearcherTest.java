package com.hemanth.rag;

import com.hemanth.rag.service.Bm25Searcher;

import java.util.List;
import java.util.Map;

public class Bm25SearcherTest {

    public static void runTests() {
        System.out.println("Running Bm25SearcherTest...");
        testIndexingAndSearch();
        testExactTechnicalKeywordMatching();
        testDeletionAndClear();
        System.out.println("-> Bm25SearcherTest PASSED!");
    }

    private static void testIndexingAndSearch() {
        Bm25Searcher bm25 = new Bm25Searcher();

        bm25.index("c1", "doc1.txt", "Spring Boot provides auto-configuration and embedded web servers.", Map.of());
        bm25.index("c2", "doc2.txt", "PostgreSQL with pgvector provides persistent vector store capabilities.", Map.of());
        bm25.index("c3", "doc3.txt", "Reciprocal Rank Fusion blends dense vector scores with sparse BM25 rankings.", Map.of());

        List<Bm25Searcher.Bm25Match> results = bm25.search("pgvector persistent", 2);
        if (results.isEmpty()) {
            throw new AssertionError("Expected matches for 'pgvector persistent'");
        }
        if (!"c2".equals(results.get(0).chunkId())) {
            throw new AssertionError("Expected c2 to be top match for 'pgvector persistent', got: " + results.get(0).chunkId());
        }
    }

    private static void testExactTechnicalKeywordMatching() {
        Bm25Searcher bm25 = new Bm25Searcher();

        bm25.index("c1", "doc1.txt", "The SimpleVectorStore keeps embeddings in memory.", Map.of());
        bm25.index("c2", "doc2.txt", "The ChatClient connects to Google Gemini flash models.", Map.of());

        List<Bm25Searcher.Bm25Match> results = bm25.search("SimpleVectorStore", 1);
        if (results.isEmpty() || !"c1".equals(results.get(0).chunkId())) {
            throw new AssertionError("Expected c1 to match 'SimpleVectorStore'");
        }
    }

    private static void testDeletionAndClear() {
        Bm25Searcher bm25 = new Bm25Searcher();

        bm25.index("c1", "doc1.txt", "First document content.", Map.of());
        bm25.index("c2", "doc2.txt", "Second document content.", Map.of());

        bm25.removeBySource("doc1.txt");
        if (bm25.size() != 1) {
            throw new AssertionError("Expected 1 chunk remaining after removing doc1.txt, got " + bm25.size());
        }

        bm25.clear();
        if (bm25.size() != 0) {
            throw new AssertionError("Expected 0 chunks remaining after clear");
        }
    }
}


package com.hemanth.rag.service;

import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory BM25 lexical search engine.
 * Complements dense vector embeddings by providing fast, exact-match keyword retrieval
 * for technical jargon, acronyms, method names, and precise identifiers.
 */
@Component
public class Bm25Searcher {

    private static final double K1 = 1.2;
    private static final double B = 0.75;

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "about", "above", "after", "again", "against", "all", "am", "an", "and", "any", "are",
            "as", "at", "be", "because", "been", "before", "being", "below", "between", "both", "but",
            "by", "did", "do", "does", "doing", "down", "during", "each", "few", "for", "from",
            "further", "had", "has", "have", "having", "he", "her", "here", "hers", "herself", "him",
            "himself", "his", "how", "i", "if", "in", "into", "is", "it", "its", "itself", "just",
            "me", "more", "most", "my", "myself", "no", "nor", "not", "now", "of", "off", "on", "once",
            "only", "or", "other", "our", "ours", "ourselves", "out", "over", "own", "same", "she",
            "should", "so", "some", "such", "than", "that", "the", "their", "theirs", "them",
            "themselves", "then", "there", "these", "they", "this", "those", "through", "to", "too",
            "under", "until", "up", "very", "was", "we", "were", "what", "when", "where", "which",
            "while", "who", "whom", "why", "will", "with", "you", "your", "yours", "yourself"
    );

    private final Map<String, ChunkPosting> postings = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> invertedIndex = new ConcurrentHashMap<>();
    private volatile long totalTokenCount;

    public record Bm25Match(String chunkId, double score) {}

    private record ChunkPosting(
            String chunkId,
            String source,
            Map<String, Integer> termFrequencies,
            int length,
            Map<String, Object> metadata
    ) {}

    public synchronized void index(String chunkId, String source, String text, Map<String, Object> metadata) {
        if (chunkId == null || text == null || text.isBlank()) {
            return;
        }

        // Remove previous entry for this chunkId if it existed
        remove(chunkId);

        List<String> tokens = tokenize(text);
        if (tokens.isEmpty()) {
            return;
        }

        Map<String, Integer> termFreqs = new HashMap<>();
        for (String token : tokens) {
            termFreqs.merge(token, 1, Integer::sum);
        }

        ChunkPosting posting = new ChunkPosting(chunkId, source, termFreqs, tokens.size(), metadata);
        postings.put(chunkId, posting);
        totalTokenCount += posting.length();

        for (String term : termFreqs.keySet()) {
            invertedIndex.computeIfAbsent(term, k -> ConcurrentHashMap.newKeySet()).add(chunkId);
        }
    }

    public synchronized void remove(String chunkId) {
        ChunkPosting existing = postings.remove(chunkId);
        if (existing != null) {
            totalTokenCount -= existing.length();
            for (String term : existing.termFrequencies().keySet()) {
                Set<String> docIds = invertedIndex.get(term);
                if (docIds != null) {
                    docIds.remove(chunkId);
                    if (docIds.isEmpty()) {
                        invertedIndex.remove(term);
                    }
                }
            }
        }
    }

    public synchronized void removeBySource(String source) {
        if (source == null) return;
        List<String> toRemove = postings.values().stream()
                .filter(p -> source.equalsIgnoreCase(p.source()))
                .map(ChunkPosting::chunkId)
                .toList();
        for (String id : toRemove) {
            remove(id);
        }
    }

    public synchronized void clear() {
        postings.clear();
        invertedIndex.clear();
        totalTokenCount = 0;
    }

    public int size() {
        return postings.size();
    }

    /**
     * Executes BM25 ranking for a search query.
     */
    public List<Bm25Match> search(String query, int topK) {
        if (query == null || query.isBlank() || topK <= 0 || postings.isEmpty()) {
            return List.of();
        }

        List<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) {
            return List.of();
        }

        int totalDocs = postings.size();
        double avgDocLength = Math.max(1.0, (double) totalTokenCount / totalDocs);

        // Candidate chunk accumulation
        Map<String, Double> chunkScores = new HashMap<>();

        for (String term : queryTokens) {
            Set<String> matchedChunkIds = invertedIndex.get(term);
            if (matchedChunkIds == null || matchedChunkIds.isEmpty()) {
                continue;
            }

            int df = matchedChunkIds.size();
            // Standard Robertson-Sparck Jones IDF
            double idf = Math.log(1.0 + (totalDocs - df + 0.5) / (df + 0.5));
            if (idf < 0.05) {
                idf = 0.05;
            }

            for (String chunkId : matchedChunkIds) {
                ChunkPosting posting = postings.get(chunkId);
                if (posting == null) continue;

                int tf = posting.termFrequencies().getOrDefault(term, 0);
                double docLen = posting.length();

                double tfWeight = (tf * (K1 + 1.0)) / (tf + K1 * (1.0 - B + B * (docLen / avgDocLength)));
                double termScore = idf * tfWeight;

                chunkScores.merge(chunkId, termScore, Double::sum);
            }
        }

        if (chunkScores.isEmpty()) {
            return List.of();
        }

        return chunkScores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(topK)
                // Query-relative max normalization falsely gives even a weak best hit
                // a confidence of 1.0. This monotonic transform retains absolute signal.
                .map(e -> new Bm25Match(e.getKey(), e.getValue() / (1.0 + e.getValue())))
                .toList();
    }

    private List<String> tokenize(String text) {
        if (text == null) return List.of();
        String cleaned = text.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_\\-\\s]", " ");

        String[] parts = cleaned.split("\\s+");
        List<String> tokens = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.length() > 1 && !STOP_WORDS.contains(part)) {
                tokens.add(part);
            }
        }
        return tokens;
    }
}


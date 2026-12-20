package com.hemanth.rag.service;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.hemanth.rag.model.DocumentInfo;
import com.hemanth.rag.model.RagStats;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages vector store persistence, document registry manifests,
 * duplicate detection, document deletion, BM25 index restoration, and in-memory
 * caching.
 */
@Service
public class VectorStoreManager {

    private static final Logger logger = LoggerFactory.getLogger(VectorStoreManager.class);

    private final VectorStore vectorStore;
    private final Bm25Searcher bm25Searcher;
    private final ObjectMapper objectMapper;

    @Value("${rag.storage.store-path:data/vector_store.json}")
    private String storePath;

    @Value("${rag.storage.manifest-path:data/documents_manifest.json}")
    private String manifestPath;

    @Value("${rag.storage.persistence-enabled:true}")
    private boolean persistenceEnabled;

    @Value("${rag.indexing.embeddings-enabled:true}")
    private boolean embeddingsEnabled;

    @Value("${spring.ai.google.genai.chat.model:gemini-2.0-flash}")
    private String chatModel;

    @Value("${spring.ai.google.genai.embedding.text.model:gemini-embedding-001}")
    private String embeddingModel;

    // Track indexed documents: fileName -> ManifestEntry
    private final Map<String, ManifestEntry> manifest = new ConcurrentHashMap<>();

    // In-memory registry of all active chunk documents: chunkId -> Document
    private final Map<String, Document> chunkRegistry = new ConcurrentHashMap<>();

    // LRU Cache for query responses / candidate lists (thread-safe)
    private final Map<String, List<Document>> queryCache = Collections
            .synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<Document>> eldest) {
                    return size() > 150;
                }
            });

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SavedChunk(
            String chunkId,
            String source,
            int chunkNumber,
            Integer pageNumber,
            String section,
            String rawText,
            String enrichedText,
            Map<String, Object> metadata) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ManifestEntry(
            String fileName,
            String fileType,
            long fileSizeBytes,
            int characterCount,
            int chunkCount,
            int pageCount,
            String uploadedAt,
            String contentHash,
            List<SavedChunk> savedChunks) {

        @JsonIgnore
        public List<String> getChunkIds() {
            if (savedChunks == null)
                return List.of();
            return savedChunks.stream().map(SavedChunk::chunkId).toList();
        }
    }

    public VectorStoreManager(VectorStore vectorStore, Bm25Searcher bm25Searcher) {
        this.vectorStore = vectorStore;
        this.bm25Searcher = bm25Searcher;
        this.objectMapper = new ObjectMapper()
                .findAndRegisterModules()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .enable(SerializationFeature.INDENT_OUTPUT);
    }

    @PostConstruct
    public synchronized void initialize() {
        if (!persistenceEnabled) {
            logger.info("Vector store persistence is disabled by configuration.");
            return;
        }

        try {
            File dataDir = new File("data");
            if (!dataDir.exists()) {
                dataDir.mkdirs();
            }

            File manifestFile = new File(manifestPath);
            if (manifestFile.exists() && manifestFile.length() > 0) {
                Map<String, ManifestEntry> loaded = objectMapper.readValue(
                        manifestFile,
                        new TypeReference<Map<String, ManifestEntry>>() {
                        });
                manifest.putAll(loaded);
                logger.info("Loaded {} document records from manifest: {}", manifest.size(), manifestPath);

                // Restore in-memory chunk registry and BM25 index on startup
                int restoredChunks = 0;
                for (ManifestEntry entry : manifest.values()) {
                    if (entry.savedChunks() != null) {
                        for (SavedChunk sc : entry.savedChunks()) {
                            Document doc = new Document(sc.chunkId(), sc.enrichedText(), sc.metadata());
                            chunkRegistry.put(sc.chunkId(), doc);
                            bm25Searcher.index(sc.chunkId(), sc.source(), sc.enrichedText(), sc.metadata());
                            restoredChunks++;
                        }
                    }
                }
                logger.info("Restored {} chunks into BM25 lexical index and chunk registry.", restoredChunks);
            }

            File vectorFile = new File(storePath);
            if (vectorFile.exists() && vectorFile.length() > 0
                    && vectorStore instanceof SimpleVectorStore simpleStore) {
                simpleStore.load(vectorFile);
                logger.info("Loaded persistent vector store from: {}", storePath);
            }
        } catch (Exception e) {
            logger.warn("Could not load existing vector store or manifest (starting fresh): {}", e.getMessage());
        }
    }

    /**
     * Checks if a document with the exact same content hash has already been
     * indexed.
     */
    public boolean isDuplicate(String fileName, String contentHash) {
        ManifestEntry existing = manifest.get(fileName);
        return existing != null && existing.contentHash().equalsIgnoreCase(contentHash);
    }

    public record IndexingResult(int embeddedCount, int totalChunks, boolean quotaExceeded) {
    }

    /**
     * Ingests a batch of documents into the vector store, BM25 index, and manifest.
     * Automatically handles replacing older chunks if the file is being
     * re-uploaded.
     */
    public synchronized IndexingResult saveIndexedDocument(
            ExtractedDocument doc,
            List<DocumentChunk> chunks,
            List<Document> springDocs) {

        // Prune previous chunks for this document if re-uploading
        deleteDocument(doc.fileName(), false);

        // 1. Always add to in-memory registry, BM25 index, and savedChunks list FIRST
        List<SavedChunk> savedChunks = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            DocumentChunk chunk = chunks.get(i);
            Document springDoc = springDocs.get(i);

            chunkRegistry.put(chunk.chunkId(), springDoc);

            Map<String, Object> metadata = new HashMap<>(springDoc.getMetadata());
            bm25Searcher.index(chunk.chunkId(), chunk.sourceFileName(), chunk.enrichedText(), metadata);

            savedChunks.add(new SavedChunk(
                    chunk.chunkId(),
                    chunk.sourceFileName(),
                    chunk.chunkNumber(),
                    chunk.pageNumber(),
                    chunk.section(),
                    chunk.rawText(),
                    chunk.enrichedText(),
                    metadata));
        }

        // Record in manifest and disk immediately so documents are never lost
        ManifestEntry entry = new ManifestEntry(
                doc.fileName(),
                doc.fileType(),
                doc.fileSizeBytes(),
                doc.totalCharacters(),
                chunks.size(),
                doc.pageCount(),
                DateTimeFormatter.ISO_INSTANT.format(Instant.now()),
                doc.sha256Hash(),
                savedChunks);
        manifest.put(doc.fileName(), entry);
        queryCache.clear();
        persistToDisk();

        // Check if vector embeddings are enabled
        if (!embeddingsEnabled) {
            logger.info("Vector embeddings are disabled via configuration (rag.indexing.embeddings-enabled=false). " +
                    "All {} chunks for '{}' are active in BM25 Lexical Engine (0 API calls, 0 quota used).",
                    springDocs.size(), doc.fileName());
            return new IndexingResult(0, springDocs.size(), false);
        }

        // 2. Add to Spring AI VectorStore in safe batches of up to 100
        final int EMBED_BATCH_SIZE = 100;
        int embeddedCount = 0;
        boolean quotaExceeded = false;

        logger.info("Indexed {} chunks for '{}' into BM25. Beginning vector embeddings...",
                springDocs.size(), doc.fileName());

        for (int i = 0; i < springDocs.size(); i += EMBED_BATCH_SIZE) {
            int end = Math.min(i + EMBED_BATCH_SIZE, springDocs.size());
            List<Document> batch = springDocs.subList(i, end);

            boolean batchSuccess = false;
            for (int attempt = 1; attempt <= 3 && !batchSuccess; attempt++) {
                try {
                    vectorStore.add(batch);
                    batchSuccess = true;
                    embeddedCount += batch.size();
                } catch (Exception e) {
                    String errorMsg = e.getMessage() != null ? e.getMessage().toLowerCase() : "";
                    if (errorMsg.contains("quota") || errorMsg.contains("429")
                            || errorMsg.contains("resource_exhausted")
                            || errorMsg.contains("rate-limit")) {
                        logger.warn(
                                "Gemini embedding API daily quota reached at chunk {}/{}. Gracefully falling back to BM25 lexical engine.",
                                i, springDocs.size());
                        quotaExceeded = true;
                        break;
                    }
                    if (attempt >= 3) {
                        logger.warn("Batch [{}..{}] embedding failed: {}. Continuing with remaining chunks...",
                                i, end, e.getMessage());
                    } else {
                        sleepQuietly(attempt * 1000L);
                    }
                }
            }

            if (quotaExceeded) {
                break;
            }

            logger.info("Embedded and indexed chunks [{}..{}] of {} for {}",
                    i + 1, end, springDocs.size(), doc.fileName());

            sleepQuietly(60);
        }

        return new IndexingResult(embeddedCount, springDocs.size(), quotaExceeded);
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 
     * Deletes a document and all its chunks from the vector store, BM25 index, and
     * manifest.
     */
    public synchronized boolean deleteDocument(String fileName) {
        return deleteDocument(fileName, true);
    }

    private synchronized boolean deleteDocument(String fileName, boolean shouldPersist) {
        ManifestEntry entry = manifest.remove(fileName);
        if (entry != null) {
            List<String> chunkIds = entry.getChunkIds();
            if (chunkIds != null && !chunkIds.isEmpty()) {
                try {
                    vectorStore.delete(chunkIds);
                } catch (Exception e) {
                    logger.warn("Vector store deletion note for {}: {}", fileName, e.getMessage());
                }
                for (String id : chunkIds) {
                    chunkRegistry.remove(id);
                }
            }
            bm25Searcher.removeBySource(fileName);
            queryCache.clear();

            if (shouldPersist) {
                persistToDisk();
            }
            logger.info("Successfully deleted document {} and its {} chunks.", fileName, entry.chunkCount());
            return true;
        }
        return false;
    }

    /**
     * Clears all documents, vectors, manifests, and persisted files.
     */
    public synchronized void clearAll() {
        List<String> allChunkIds = new ArrayList<>(chunkRegistry.keySet());
        if (!allChunkIds.isEmpty()) {
            try {
                vectorStore.delete(allChunkIds);
            } catch (Exception ignored) {
            }
        }

        manifest.clear();
        chunkRegistry.clear();
        bm25Searcher.clear();
        queryCache.clear();

        try {
            File vectorFile = new File(storePath);
            if (vectorFile.exists()) {
                vectorFile.delete();
            }
            File manifestFile = new File(manifestPath);
            if (manifestFile.exists()) {
                manifestFile.delete();
            }
            logger.info("Cleared all vector store data and manifests.");
        } catch (Exception e) {
            logger.warn("Error deleting storage files: {}", e.getMessage());
        }
    }

    public synchronized void persistToDisk() {
        if (!persistenceEnabled)
            return;

        try {
            File manifestFile = new File(manifestPath);
            File parentDir = manifestFile.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs();
            }
            objectMapper.writeValue(manifestFile, manifest);

            if (vectorStore instanceof SimpleVectorStore simpleStore) {
                File vectorFile = new File(storePath);
                if (vectorFile.getParentFile() != null && !vectorFile.getParentFile().exists()) {
                    vectorFile.getParentFile().mkdirs();
                }
                simpleStore.save(vectorFile);
            }
            logger.info("Saved vector store and manifest to disk. Total documents: {}", manifest.size());
        } catch (Exception e) {
            logger.error("Failed to persist vector store or manifest: {}", e.getMessage(), e);
        }
    }

    public List<DocumentInfo> listDocuments() {
        return manifest.values().stream()
                .map(e -> new DocumentInfo(
                        e.fileName(),
                        e.fileType(),
                        e.fileSizeBytes(),
                        e.characterCount(),
                        e.chunkCount(),
                        e.pageCount(),
                        e.uploadedAt(),
                        e.contentHash()))
                .sorted(Comparator.comparing(DocumentInfo::fileName))
                .toList();
    }

    public RagStats getStats() {
        int totalChunks = manifest.values().stream().mapToInt(ManifestEntry::chunkCount).sum();
        long storeSize = 0;
        File f = new File(storePath);
        if (f.exists()) {
            storeSize = f.length();
        }

        return new RagStats(
                manifest.size(),
                totalChunks,
                storeSize,
                persistenceEnabled,
                queryCache.size(),
                chatModel,
                embeddingModel,
                "HYBRID_VECTOR_BM25");
    }

    public Document getChunkDocument(String chunkId) {
        return chunkRegistry.get(chunkId);
    }

    public void registerChunkDocument(String chunkId, Document doc) {
        chunkRegistry.put(chunkId, doc);
    }

    public List<Document> getCachedQuery(String queryKey) {
        return queryCache.get(queryKey);
    }

    public void putCachedQuery(String queryKey, List<Document> results) {
        queryCache.put(queryKey, results);
    }

    public boolean hasDocuments() {
        return !manifest.isEmpty() || bm25Searcher.size() > 0;
    }
}

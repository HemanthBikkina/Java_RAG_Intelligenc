package com.hemanth.rag.controller;

import com.hemanth.rag.model.AskRequest;
import com.hemanth.rag.model.AskResponse;
import com.hemanth.rag.model.DocumentInfo;
import com.hemanth.rag.model.RagStats;
import com.hemanth.rag.model.UploadResponse;
import com.hemanth.rag.service.RagService;
import com.hemanth.rag.service.VectorStoreManager;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * REST controller exposing document ingestion, hybrid search
 * question-answering,
 * document management, and performance statistics.
 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class RagController {

    private final RagService ragService;
    private final VectorStoreManager vectorStoreManager;

    public RagController(RagService ragService, VectorStoreManager vectorStoreManager) {
        this.ragService = ragService;
        this.vectorStoreManager = vectorStoreManager;
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UploadResponse upload(@RequestPart("file") MultipartFile file) throws Exception {
        return ragService.ingest(file);
    }

    @GetMapping("/documents")
    public ResponseEntity<List<DocumentInfo>> listDocuments() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(vectorStoreManager.listDocuments());
    }

    @DeleteMapping("/documents/{fileName}")
    public ResponseEntity<Map<String, Object>> deleteDocument(@PathVariable("fileName") String fileName) {
        boolean deleted = vectorStoreManager.deleteDocument(fileName);
        if (deleted) {
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Document " + fileName + " and its vectors were removed."));
        } else {
            return ResponseEntity.status(404).body(Map.of(
                    "status", "not_found",
                    "message", "Document " + fileName + " was not found."));
        }
    }

    @DeleteMapping("/documents")
    public Map<String, Object> clearAllDocuments() {
        vectorStoreManager.clearAll();
        return Map.of(
                "status", "success",
                "message", "All documents and vectors have been cleared.");
    }

    @PostMapping("/ask")
    public AskResponse ask(@Valid @RequestBody AskRequest request) {
        return ragService.ask(request);
    }

    @GetMapping("/stats")
    public ResponseEntity<RagStats> getStats() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(vectorStoreManager.getStats());
    }

    @GetMapping("/models")
    public ResponseEntity<Map<String, Object>> getModels() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "activeChatModel", ragService.getConfiguredChatModel(),
                        "availableChatModels", ragService.getAvailableChatModels(),
                        "availableEmbeddingModels", ragService.getAvailableEmbeddingModels()));
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "status", "UP",
                        "service", "Java RAG Intelligence API",
                        "vectorStore", "PostgreSQL pgvector (Neon Cloud)",
                        "indexedDocuments", vectorStoreManager.getStats().totalDocuments(),
                        "indexedChunks", vectorStoreManager.getStats().totalChunks(),
                        "retrievalStrategy", "HYBRID_VECTOR_BM25"));
    }
}

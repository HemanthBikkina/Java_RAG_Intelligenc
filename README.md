# Java RAG Intelligence — Upgraded Hybrid RAG Engine

> For the complete project walkthrough, class-by-class code map, algorithms, request flows, and presentation explanations, see [docs/JAVA_RAG_FINAL_GUIDE.md](docs/JAVA_RAG_FINAL_GUIDE.md).

**Project:** Enterprise Document Question Answering using Java, Spring Boot, Spring AI and Google Gemini  
**Architecture:** Hybrid Dense-Sparse Retrieval (Embedding Vectors + BM25 Lexical) via Reciprocal Rank Fusion (RRF)  
**Runtime baseline:** Java 17+, Maven 3.9+  
**Spring AI:** 2.0.2  
**Spring Boot:** 4.0.9

This upgraded RAG engine ingests PDF, DOCX, TXT, MD, CSV, and JSON documents, parses them with page- and section-level structure, creates contextually enriched text chunks, indexes them into a dual-engine vector store and in-memory BM25 lexical index, persists the index to disk automatically across restarts, retrieves relevant chunks using Reciprocal Rank Fusion (RRF), filters relevance with dynamic similarity thresholds, and prompts Google Gemini to produce factual answers with verifiable inline citations (`[1]`, `[2]`).

---

## 1. What's Upgraded in this Release?

- **Hybrid Retrieval (Dense + Sparse RRF)**: Blends cosine vector similarity with BM25 lexical search using Reciprocal Rank Fusion, ensuring both semantic intent and exact technical terminology (code symbols, acronyms, method names) are matched.
- **Contextual Chunk Enrichment**: Prepend document, section, and page breadcrumbs to each chunk (`[Document | Section | Page]`), dramatically improving embedding relevancy (Anthropic Contextual Retrieval pattern).
- **Page-Aware Extraction**: PDFBox extracts text page by page, tracking exact `pageNumber` so source citations can report the physical page of each citation.
- **Table & Multi-Format Parsing**: Apache POI formats Word DOCX tables as Markdown pipe tables; CSV files are parsed into structured key-value rows; Markdown headers and sections are preserved.
- **Zero-Docker Disk Persistence**: Automatically saves vectors to `data/vector_store.json` and manifests to `data/documents_manifest.json`. Upon reboot, vectors load instantly without paying API costs to re-embed.
- **Document Management & Deduplication**: Full document library API (`GET /api/documents`, `DELETE /api/documents/{name}`, `DELETE /api/documents`), with SHA-256 content deduplication preventing redundant embeddings.
- **Hallucination Guardrails & Inline Citations**: Strict prompt grounding with verifiable inline citations (`[1]`, `[2]`), plus automatic zero-cost fallback when query relevance is below threshold.
- **Observability Metrics**: Every answer returns granular latency breakdown (retrieval time, generation time, total time) and match confidence percentage.
- **Modern Web Studio UI**: Sleek, responsive developer dashboard featuring drag-and-drop file ingestion, document management with per-document delete, real-time Markdown rendering, interactive citation tags linking to sources, and dynamic tuning sliders.

---

## 2. Requirements

- JDK 17 or newer.
- Maven 3.9 or newer.
- Internet access for Gemini API calls.
- A Gemini API key from Google AI Studio.

---

## 3. Configure the Gemini API Key (PowerShell)

Open PowerShell in `Java_RAG_Intelligence_Seminar`:

```powershell
$env:GEMINI_API_KEY = "YOUR_GEMINI_API_KEY"
$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://YOUR_POSTGRES_HOST:5432/YOUR_DATABASE?sslmode=require"
$env:SPRING_DATASOURCE_USERNAME = "YOUR_DATABASE_USER"
$env:SPRING_DATASOURCE_PASSWORD = "YOUR_DATABASE_PASSWORD"
```

The application defaults to a local PostgreSQL database at `localhost:5432/java_rag`. Set all three datasource variables above for a hosted database, or start PostgreSQL locally and create the `java_rag` database. The database must have pgvector available. These settings can also be placed in the project `.env` file; never commit real credentials.

Optional model overrides:

```powershell
$env:GEMINI_CHAT_MODEL = "gemini-2.5-flash"
$env:GEMINI_EMBEDDING_MODEL = "gemini-embedding-001"
```

---

## 4. Run the Application

```powershell
mvn clean package -DskipTests
mvn spring-boot:run
```

Open the web dashboard:

```text
http://localhost:8080
```

Health check:

```text
http://localhost:8080/api/health
```

---

## 5. REST API Reference

### Health Check

```http
GET http://localhost:8080/api/health
```

### Ingest a Document

```http
POST http://localhost:8080/api/documents
Content-Type: multipart/form-data
file: <PDF, DOCX, TXT, MD, CSV, or JSON file>
```

### List Indexed Documents

```http
GET http://localhost:8080/api/documents
```

### Delete a Specific Document

```http
DELETE http://localhost:8080/api/documents/{fileName}
```

### Clear All Documents

```http
DELETE http://localhost:8080/api/documents
```

### Ask a Question (with Optional Tuning Parameters)

```http
POST http://localhost:8080/api/ask
Content-Type: application/json

{
  "question": "What are the two major stages of a RAG workflow?",
  "topK": 4,
  "minScore": 0.35,
  "hybridWeight": 0.70
}
```

Example response:

```json
{
  "answer": "A typical RAG workflow consists of two major stages: the indexing stage and the query stage [1]...",
  "sources": [
    {
      "fileName": "rag-introduction.txt",
      "chunkId": "f7d3a2b1-...",
      "chunkNumber": 1,
      "pageNumber": 1,
      "section": "INDEXING STAGE",
      "similarityScore": 0.942,
      "excerpt": "A typical RAG workflow has two major stages: indexing and querying..."
    }
  ],
  "retrievedChunkCount": 2,
  "metrics": {
    "retrievalLatencyMs": 42,
    "generationLatencyMs": 780,
    "totalLatencyMs": 822,
    "retrievedChunkCount": 2,
    "topSimilarityScore": 0.942,
    "retrievalStrategy": "HYBRID_VECTOR_BM25"
  }
}
```

### Get Performance & Storage Statistics

```http
GET http://localhost:8080/api/stats
```

---

## 6. Configuration Properties (`application.yml`)

```yaml
rag:
  storage:
    persistence-enabled: true
    store-path: data/vector_store.json
    manifest-path: data/documents_manifest.json
  retrieval:
    top-k: 4
    min-similarity-score: 0.35
    hybrid-search-enabled: true
    dense-weight: 0.70
  chunking:
    chunk-size: 1000
    overlap: 150
```

---

## 7. Official References

- Spring AI Reference: https://docs.spring.io/spring-ai/reference/
- Google Gemini API: https://ai.google.dev/gemini-api/docs
- Apache PDFBox 3.0: https://pdfbox.apache.org/
- Apache POI: https://poi.apache.org/
- Google AI Studio: https://aistudio.google.com/

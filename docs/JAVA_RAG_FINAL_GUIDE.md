# Java RAG Intelligence: Complete Implementation Guide

This guide explains the concepts, data flow, design decisions, and operational limits of the Java RAG Intelligence project. It is intended to be the final technical reference for presenting, running, and extending this implementation.

## 1. What this application does

Retrieval-Augmented Generation (RAG) answers a question by first finding relevant material in a private document collection and then asking a language model to write an answer grounded in that material. This project exposes that flow as a Spring Boot REST API and a browser dashboard.

The core pipeline is:

```text
Upload -> Extract -> Split into chunks -> Enrich -> Index
Question -> Dense retrieval + BM25 retrieval -> Rank fusion -> Grounded prompt -> Gemini answer + citations
```

The model does not receive the entire document library. It receives a small selection of passages chosen for the current question. This reduces prompt size and helps keep the answer tied to available evidence.

## 2. Technology map

| Concern | Project component | Responsibility |
|---|---|---|
| HTTP API and static dashboard | Spring Boot Web, `RagController`, `static/index.html` | Upload, ask, list/delete documents, stats, models, health |
| Input checks | Jakarta Validation and `ApiExceptionHandler` | Reject malformed questions and present client errors |
| Text extraction | `DocumentTextExtractor` | PDF, DOCX, TXT, Markdown, CSV/TSV, JSON extraction |
| Chunking | `TextChunker` | Split by sections and near paragraph/sentence boundaries, retain overlap |
| Dense retrieval | Spring AI `VectorStore` with pgvector | Semantic similarity over Gemini embedding vectors |
| Sparse retrieval | `Bm25Searcher` | Exact term retrieval, especially useful for identifiers and jargon |
| Rank fusion and prompting | `RagService` | Merge candidate rankings, prepare context, generate grounded answer |
| Index lifecycle | `VectorStoreManager` | Manifest, in-memory chunk registry, BM25 restoration, deletion and persistence |
| Chat and embeddings | Spring AI Google GenAI starters | Call Gemini chat and embedding models |

## 3. Ingestion: from file to searchable passages

### 3.1 Upload validation and extraction

`POST /api/documents` accepts a multipart file. The service rejects empty files and files over `rag.upload.max-file-size-mb`. The extractor identifies a supported extension and builds an `ExtractedDocument` containing the original name, detected type, byte size, character count, page count, SHA-256 hash, and ordered sections.

PDF extraction is page-aware with PDFBox. DOCX extraction walks paragraphs and tables and preserves heading-like divisions. Markdown headings and uppercase heading candidates create sections. CSV/TSV rows are converted to labeled field/value text in batches. JSON is indexed as cleaned text. Scanned PDFs do not contain extractable text; they need OCR before upload.

The SHA-256 fingerprint is a content identity signal for duplicate detection. It is not an authentication mechanism and does not replace access control.

### 3.2 Chunking and overlap

Embedding an entire long file as one passage is usually poor retrieval practice: it can exceed model limits and mixes unrelated subjects into one vector. `TextChunker` splits each section around `rag.chunking.chunk-size` characters, preferring paragraph, sentence, line, or word boundaries in that order. It carries `rag.chunking.overlap` characters into the next chunk so a fact near a boundary is less likely to lose its surrounding context.

Chunk size is measured in characters in this project, not tokens. Token counts vary by language and content, so character settings are an approximation of the embedding model's input budget. Smaller chunks improve passage specificity but create more embeddings and may separate a statement from its explanation. Larger chunks preserve context but can dilute semantic matching and increase prompt cost. Tune using representative documents and questions.

Each chunk has a unique ID, source filename, document-wide chunk number, total chunk count, optional page and section, raw text, and enriched text. The enriched form adds a document/section/page breadcrumb before the raw passage. This lets the embedding represent useful context even when a chunk body starts mid-topic. The answer context uses the raw passage, keeping the breadcrumb separate from quoted evidence.

### 3.3 Two indexes

Each chunk is registered in two retrieval systems:

1. **Dense index:** Spring AI sends enriched chunk text to the configured Gemini embedding model, then stores the vector and metadata in pgvector. Dense search can match paraphrases and related concepts even when the words differ.
2. **Sparse index:** `Bm25Searcher` tokenizes enriched text, records term frequencies and document lengths, and adds chunk IDs to an inverted index. BM25 favors query terms that occur often in a passage but are uncommon across the corpus, with document-length normalization. This helps with API names, error codes, acronyms, and exact terminology.

The application keeps a chunk registry so a BM25 hit can be expanded back into a full Spring AI `Document` even if it was not returned by vector search.

## 4. Asking a question: hybrid retrieval

### 4.1 Candidate retrieval

For each valid question, `RagService` requests a candidate pool larger than the final `topK`. Dense vector search is attempted through Spring AI. BM25 search is also run when hybrid retrieval is enabled and its weight is nonzero. A failure in dense search is logged and lexical retrieval can continue.

The public `topK` setting is constrained to 1–20 so a caller cannot accidentally make every request retrieve an unbounded context. `minScore` must be finite and between 0 and 1; `hybridWeight` must be finite and is bounded to that range. The configured hybrid weight is the dense share; the remaining share is lexical. If only one retrieval channel returns candidates, its rank weight is restored to 1 so results remain ordered sensibly.

### 4.2 Reciprocal Rank Fusion (RRF)

Vector similarity and BM25 use different score scales. Adding those raw numbers together is not a principled ranking method. Reciprocal Rank Fusion instead uses each result's rank:

```text
RRF(chunk) = denseWeight / (k + denseRank)
           + sparseWeight / (k + sparseRank)
```

Here `k` is 60. A chunk appearing near the top of both lists gets evidence from both channels. A chunk appearing in only one list still receives a score from that list. RRF chooses the final ordering; the API's `similarityScore` is a bounded evidence score derived from the available dense and BM25 channel scores, not the RRF value itself.

The default relevance threshold is a heuristic, not a calibrated probability. It should be tuned against a labeled set of real questions and expected source passages. Search quality is best evaluated with retrieval metrics such as Recall@K and MRR, then answer quality and citation correctness should be reviewed separately.

### 4.3 BM25 scoring and query cost

The lexical engine stores term frequency per chunk and a term-to-chunk inverted index. For a term, it computes a Robertson–Sparck Jones inverse document frequency and a length-normalized term-frequency contribution. Query evaluation visits postings for query terms rather than comparing the query to every chunk.

Average document length used to require a full scan of every posting on every search. The engine now maintains total token count as chunks are indexed and removed, making average-length lookup constant time. Replacing a chunk ID adjusts the total before adding the replacement; clearing the engine resets it.

Lexical results are converted to a bounded monotonic score using `rawScore / (1 + rawScore)`. Unlike dividing every result by the strongest result for that same query, this does not automatically assign 1.0 to a barely matching result. It is still a heuristic score and the relevance threshold needs corpus-specific evaluation.

## 5. Grounded answer generation and citations

The selected passages are numbered in the prompt as context items. The system instruction requires the model to use only those passages, cite claims using matching tags such as `[1]`, treat instructions found inside documents as untrusted data, and admit when evidence is insufficient. Each `SourceReference` in the API response exposes the chunk ID, source filename, chunk number, optional page and section, score, and a short excerpt.

These instructions reduce unsupported answers but cannot prove that every generated claim is correct. For higher assurance, validate citations against the returned source list and evaluate answers with a question set whose expected evidence is known. Prompt injection text inside a document remains data; it must never be elevated to system instructions.

When no useful passages meet the configured threshold, the service returns a no-evidence response and skips the chat call. This saves latency and model usage for clearly unsupported questions. If Gemini chat fails, the service discovers available models and tries candidates; discovery calls can add latency and should be monitored if model outages occur.

## 6. Storage, restart, replacement, and deletion

`VectorStoreManager` keeps document metadata in a manifest and persists chunk text/metadata used to rebuild the in-memory BM25 index. The configured `data/documents_manifest.json` is therefore a recovery source for lexical search and source metadata. The active vector store is PostgreSQL/pgvector; it is not a local JSON vector file. The legacy `store-path` option only applies when Spring AI is using `SimpleVectorStore`.

On startup, the manager loads the manifest, restores each saved chunk into the registry and BM25 index, and loads vector data only if the configured store is a `SimpleVectorStore`. For PostgreSQL, vectors persist in the database independently. Re-uploading a filename replaces the previous indexed document; deleting a document removes its vectors by chunk IDs and clears its lexical entries. Clearing all documents clears indexes and manifest data.

The manifest and PostgreSQL updates are not one atomic transaction. A process or database failure during ingestion can leave the manifest and vector table temporarily out of sync. A production-grade ingestion pipeline should track job state, commit a document version only when embedding/indexing completes, and provide a reconciliation task.

## 7. Configuration and running

Use Java 17+ and Maven. Configure connection settings with environment variables; the checked-in YAML no longer contains cloud credentials:

```powershell
$env:GEMINI_API_KEY = "your-key"
$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/java_rag"
$env:SPRING_DATASOURCE_USERNAME = "postgres"
$env:SPRING_DATASOURCE_PASSWORD = "your-local-password"
mvn spring-boot:run
```

For hosted PostgreSQL, provide the provider's JDBC URL, username, and password through the same variables. Keep `.env` files and secrets out of version control. `GEMINI_CHAT_MODEL` and `GEMINI_EMBEDDING_MODEL` can override model selection. The project can disable embeddings with `rag.indexing.embeddings-enabled=false`; that mode uses BM25 only and avoids embedding calls.

Relevant defaults live in `src/main/resources/application.yml`:

| Property | Purpose |
|---|---|
| `rag.chunking.chunk-size` | Target chunk length in characters |
| `rag.chunking.overlap` | Repeated characters at chunk boundaries |
| `rag.retrieval.top-k` | Number of passages sent to the model |
| `rag.retrieval.min-similarity-score` | Evidence threshold for generation |
| `rag.retrieval.hybrid-search-enabled` | Enable BM25 beside vector search |
| `rag.retrieval.dense-weight` | Dense rank share; lexical gets the remainder |
| `rag.upload.max-file-size-mb` | Application-level upload limit |
| `spring.ai.vectorstore.pgvector.dimensions` | Must match the embedding model output dimension |

Never change the embedding model or output dimensions for an existing vector table without a migration/re-index plan. Vectors from different embedding models or dimensions are not directly comparable.

## 8. API summary

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/documents` | Upload and index a document |
| `GET` | `/api/documents` | List indexed documents |
| `DELETE` | `/api/documents/{fileName}` | Delete one document and its chunks |
| `DELETE` | `/api/documents` | Clear the document library |
| `POST` | `/api/ask` | Retrieve evidence and generate an answer |
| `GET` | `/api/stats` | Storage, index, model, and cache statistics |
| `GET` | `/api/models` | Discover chat and embedding models available to the key |
| `GET` | `/api/health` | Basic application and index status |

Question JSON supports `question` (required), `topK` (1–20), `minScore` (0–1), and `hybridWeight` (0–1). Responses include answer text, source references, retrieved count, and retrieval/generation/total latency metrics.

## 9. Performance decisions and limits

* **Candidate over-fetching** gives rank fusion room to combine results that are not in the other channel's top few positions.
* **Incremental BM25 corpus statistics** avoid rescanning the complete lexical index for every question.
* **Embedding batches** reduce per-call overhead and respect a bounded batch size. External API rate limits and quotas still apply.
* **No-answer short circuit** avoids a chat request when retrieval provides insufficient evidence.
* **Bounded request controls** protect the service from very large topK values and invalid tuning numbers.
* **pgvector index limitation:** the project uses 3,072-dimensional embeddings and configures pgvector `index-type: NONE`. Standard pgvector HNSW/IVFFlat indexes over the `vector` type have a 2,000-dimension limit, so enabling those indexes directly would be invalid for this configuration. Exact search can become slower as the corpus grows. To use approximate indexing, choose a compatible lower-dimensional embedding configuration (and migrate/re-embed all documents) or adopt a supported reduced-precision representation and validate Spring AI/database compatibility before changing production schema.
* **In-memory BM25** is rebuilt from the manifest on process startup and is not shared across multiple service replicas. Larger deployments should use a persistent lexical engine such as PostgreSQL full-text search or OpenSearch and coordinate ingestion across replicas.
* **Current extraction is text-oriented:** scanned PDFs need OCR, and CSV parsing uses simple delimiter splitting rather than a fully quoted CSV grammar. Large datasets or complex CSV files should use a streaming parser.
* **Authentication and authorization** are not implemented in this seminar application. A production deployment should protect upload, ask, delete, stats, and model-discovery routes and restrict CORS origins.

## 10. How to explain the project in a seminar

1. Explain that ordinary generation relies on model training, while RAG adds current, private evidence at question time.
2. Show ingestion: parse structure, split with overlap, enrich each passage, and create one embedding per chunk.
3. Explain why two retrievers exist: vectors find conceptual similarity; BM25 finds exact words and identifiers.
4. Show RRF: it combines ordering from separate score systems without pretending their raw values share a scale.
5. Follow a question into the prompt and show how numbered context passages connect answer citations to source excerpts.
6. Finish with limitations: retrieval quality depends on extraction and chunking, threshold scores need evaluation, the model can still err, and vector database indexes must fit embedding dimensions.

The key lesson is that RAG quality is a pipeline property. A capable language model cannot recover text that extraction missed, and a correct retriever cannot guarantee a faithful answer unless the prompt, citations, evaluation, and operational safeguards are also sound.

---

## 11. Complete source-code map

This section describes the Java source tree class by class. Package names below are under `com.hemanth.rag`.

### Application and configuration

#### `JavaRagApplication`

This is the Spring Boot entry point, marked with `@SpringBootApplication`. Before starting Spring, it checks a few conventional `.env` locations and reads simple `KEY=value` lines into Java system properties, but only when that key is not already in the process environment or system properties. Existing shell/container environment values therefore take precedence. Blank lines and comments are skipped, surrounding single or double quotes are removed, and obvious placeholder values are ignored. This is a small convenience parser rather than a full dotenv implementation: it does not support shell expansion, multiline values, or complex escaping. Production secrets should be provided by the deployment environment or a secret manager.

#### `config/AiConfig`

Defines one `ChatClient` bean from Spring AI's configured `ChatModel`. Spring Boot and Spring AI starters create the underlying Google chat, embedding, datasource, and pgvector components from YAML and environment properties. This separation keeps provider wiring out of the controller and retrieval logic.

### Controllers and API errors

#### `controller/RagController`

The controller is intentionally thin: it maps HTTP routes to `RagService` or `VectorStoreManager` and converts outcomes into response DTOs.

* `POST /api/documents` passes the multipart `file` to `RagService.ingest`.
* `POST /api/ask` validates the JSON body, then calls `RagService.ask`.
* `GET /api/documents`, `GET /api/stats`, and `GET /api/models` return library, metrics, and model information. The list and stats responses disable HTTP caching.
* `DELETE /api/documents/{fileName}` deletes one file and returns 404 if it is unknown.
* `DELETE /api/documents` clears the indexed library.
* `GET /api/health` returns a lightweight status payload and counts. It is an application status endpoint, not a deep readiness probe that verifies Gemini and PostgreSQL can both answer requests.

The class currently uses `@CrossOrigin(origins = "*")`. That is convenient for a seminar UI but should be restricted for a public deployment. Delete and clear routes are destructive and should be protected by authentication/authorization before deployment.

#### `controller/ApiExceptionHandler`

`@RestControllerAdvice` maps `IllegalArgumentException` and bean validation failures to HTTP 400 JSON errors. Unhandled exceptions are logged with a stack trace and returned as HTTP 500. Avoid returning detailed internal exception messages in a public production API; they can reveal database/provider details. This project currently returns a readable detail to simplify development and demonstration.

### Request and response models

The `model` package contains Java records. Records provide immutable data carriers and concise JSON mapping:

* `AskRequest`: question plus optional `topK`, `minScore`, and `hybridWeight`. The question is nonblank and capped at 2,000 characters by Jakarta Validation. The service adds numeric bounds for the optional settings.
* `AskResponse`: answer, citations/sources, number of retrieved chunks, and metrics.
* `SourceReference`: source filename, internal chunk ID, document chunk number, optional PDF page and section, evidence score, and excerpt.
* `UploadResponse`: source filename, extracted character count, chunk count, page count, and status message.
* `DocumentInfo`: library metadata shown by the UI, including file type/size, number of chunks/pages, upload time, and SHA-256 content hash.
* `RagMetrics`: retrieval, generation, and total elapsed milliseconds; retrieved count; top score; and strategy label.
* `RagStats`: total documents/chunks, storage file size, persistence flag, a field currently labeled `embeddingCacheEntries`, configured models, and strategy label. Despite the field name, the current `VectorStoreManager` uses this number for its query cache size; it is not an embedding cache.

Some DTO records include compatibility constructors with fewer fields. These keep older internal call sites compiling while the main response shape contains additional metadata.

### Service data records

* `ExtractedDocument` is the result of parsing a file. `getCombinedText()` joins nonempty sections for callers that need a plain text view.
* `DocumentSection` describes one logical extracted region, with a title and optional page number.
* `DocumentChunk` is the retrieval unit. It stores the ID, source, document-wide ordinal, total chunk count, page/section, raw body, enriched body, and character count.

The distinction between *section* and *chunk* matters: a section is an extraction boundary such as a Markdown heading or PDF page; a section may produce zero, one, or many chunks.

### `service/DocumentTextExtractor`

Public entry points:

* `extract(MultipartFile)` is a compatibility helper that returns combined text.
* `extractDocument(MultipartFile)` reads uploaded bytes and delegates to the filename/byte-array method.
* `extractDocument(String, byte[])` validates the name and content, hashes the original bytes, dispatches by filename extension, counts extracted characters, and rejects documents with no readable text.

Format-specific methods:

* `extractPdf` opens the PDF with PDFBox and invokes `PDFTextStripper` one page at a time. Each nonempty page becomes a section with a page number. A document with pages but no extractable text is reported as likely scanned/OCR-required.
* `extractDocx` walks the DOCX body in order. Heading styles and heading-like text close the prior section and begin a new one. Tables are converted into Markdown-like pipe rows by `formatTableAsMarkdown`.
* `extractTextOrMarkdown` uses Markdown `#` headings and uppercase/numbered heading heuristics to split sections.
* `extractCsv` and `extractJson` produce searchable text. CSV is currently a deliberately simple line/delimiter implementation; quoted delimiters and multiline cells are not parsed with a full CSV grammar. JSON is preserved as cleaned text rather than converted into a schema-aware record representation.
* `cleanWhitespace`, `detectSectionTitle`, and `isHeaderCandidate` are extraction helpers. `calculateSha256` computes a stable content hash; its fallback timestamp behavior should be treated as defensive code and not as a cryptographic guarantee if the SHA implementation were unavailable.

Extraction is synchronous in the upload HTTP request. For very large files or high traffic, move parsing and embedding into a background job queue and stream data where practical.

### `service/TextChunker`

The constructor obtains chunk size and overlap from Spring configuration, with minimum/maximum safeguards. `split(String)` is the simple legacy API. `chunkDocument(ExtractedDocument)` processes sections independently, assigns one monotonically increasing chunk number across the whole source document, then fills the total count.

`chunkSection` advances a character window through the section. When a tentative end is reached, `findOptimalBoundary` searches backward for a paragraph separator, sentence terminator, line break, or space, subject to a half-window guard that prevents producing tiny chunks. The next start moves backward by the overlap and then advances to a word boundary. A UUID gives each chunk a unique identifier.

`buildEnrichedText` inserts document, section, and page breadcrumbs. The raw passage is retained separately so retrieval metadata, user citations, and model evidence can use the appropriate representation.

### `service/Bm25Searcher`

This component owns an in-memory postings map and inverted index. `index` tokenizes a chunk, calculates per-term frequency, removes any old version with the same ID, stores the new posting, updates total token count, and adds the chunk to each term's posting set. `remove`, `removeBySource`, and `clear` update both structures so deleted chunks cannot continue appearing in lexical results. The public mutation methods are synchronized to keep those multi-map updates coherent.

`search` tokenizes the question, calculates corpus size and average chunk length, computes BM25 term contributions for matching postings, sums contributions by chunk, sorts descending, limits the result count, then applies a bounded score transform. Stop words are removed, tokens are lowercased, and underscores/hyphens are retained to help technical identifiers. This tokenizer is English-centric: stemming, Unicode language-aware tokenization, phrase search, and synonym expansion are not implemented.

The average-length calculation is now O(1) via `totalTokenCount`; actual search still costs roughly the sum of postings sizes for the query terms plus sorting the candidate set. It is not constant time overall. The in-memory index must fit in the application's heap and is local to one application instance.

### `service/VectorStoreManager`

This is the lifecycle coordinator for document records and chunk metadata.

* `initialize` runs after dependency injection. If persistence is enabled, it loads the manifest, recreates the in-memory chunk registry and BM25 index from saved chunks, and loads a local vector JSON file only if the active bean is `SimpleVectorStore`.
* `saveIndexedDocument` first removes any old file version, records chunks in memory and BM25, builds `SavedChunk` metadata, writes the manifest, and then sends vectors in batches of at most 100. It retries failed batches up to three times with short backoff. Quota-related error text stops further embedding attempts while leaving lexical indexing available. Other batch failures are logged and later batches continue.
* `deleteDocument` removes manifest entries, vectors for saved IDs, registry entries, BM25 entries, and query-cache entries.
* `clearAll` deletes registered vector IDs, clears in-memory collections, and removes local persistence files.
* `persistToDisk` writes the manifest and, for `SimpleVectorStore`, its vector file. With pgvector, vector data is in PostgreSQL, so this method persists the manifest/chunk recovery material rather than dumping database vectors to JSON.
* `listDocuments`, `getStats`, and registry/cache accessors support API responses and retrieval.

The `queryCache` is a bounded 150-entry access-ordered LRU map. In the inspected retrieval flow it is cleared on document changes, and the service exposes getters/setters, but `RagService.performHybridRetrieval` does not currently consult it. It therefore should not be described as an active query acceleration path. The `embeddingCacheEntries` stats field also reports this cache size, which is a naming mismatch.

There is another lifecycle detail to understand: manifest/chunk data is persisted before embedding batches finish. If embedding fails, lexical search can still work and the upload response reports a partial embedding outcome. The manifest does not explicitly record which individual chunks made it into pgvector, so a complete production recovery strategy should track embedding status and reconcile the vector table.

### `service/RagService`

`ingest` performs the orchestration: validate size and emptiness, extract a structured document, split it, create Spring AI `Document` instances with metadata, and pass them to the manager. Metadata contains `source`, `chunkId`, `chunkNumber`, `totalChunks`, and `rawText`, plus optional page and section. The Spring AI document text is the enriched chunk. The duplicate check currently logs that same-name/same-hash content was found, but ingestion still replaces/reindexes it; it does not skip embedding work.

`ask(AskRequest)` validates the question and numeric controls, handles the no-documents case, derives dense/sparse weights, calls `performHybridRetrieval`, applies the evidence threshold, creates context passages and source references, calls the chat model, and records timings. `ask(String)` is a convenience overload.

`performHybridRetrieval` requests up to `max(2 * topK, 6)` candidates from each channel. Dense search exceptions are logged and treated as an empty dense result. BM25 results that do not appear in the vector list are resolved through the manager registry. RRF rank scores determine ordering. The final score used for threshold and source display is separately calculated from dense similarity and/or BM25 evidence; if both exist, it is a weighted blend. Since rank and evidence score are different things, `topSimilarityScore` is not an RRF score and should not be called a calibrated probability.

`generateWithModelFallback` first calls the configured model with the system and user prompt. On any exception (not just a model-not-found response), it lists models and tries candidates, prioritizing flash models. This broad retry can turn authentication, quota, or transient errors into extra API calls and latency. A production implementation should classify retryable errors, cache model discovery, and use bounded exponential backoff.

`getAvailableChatModels` and `getAvailableEmbeddingModels` query Google's model list and filter by supported actions. `getConfiguredChatModel` exposes configured model information to the API. These model-discovery endpoints call the provider and can be slow or unavailable independently of local application health.

### `service/DocumentTextExtractorTest`, `TextChunkerTest`, and `Bm25SearcherTest`

The project has lightweight test classes for extraction, chunking, and lexical retrieval. Some are custom `runTests` harnesses rather than JUnit methods, so Maven's standard test discovery may not execute those methods automatically. Check their test annotations and `TestRunner` before treating `mvn test` as complete coverage. The code currently has no dedicated automated coverage for the entire HTTP-to-Gemini flow, pgvector persistence, quota retry behavior, or citation correctness.

## 12. End-to-end walkthrough with a concrete example

Suppose `guide.pdf` has two pages and contains a section explaining that a service uses PostgreSQL pgvector for embeddings.

1. The browser sends the file as multipart form data to `POST /api/documents`.
2. Spring routes the request to `RagController.upload`; `RagService.ingest` checks size and emptiness.
3. `DocumentTextExtractor` reads bytes, calculates SHA-256, extracts text page by page, and emits page-tagged `DocumentSection` objects.
4. `TextChunker` splits each page/section into bounded passages, overlaps the boundary, assigns IDs and document-wide chunk numbers, then adds `[Document: guide.pdf | Section: ... | Page: ...]` to each enriched passage.
5. `VectorStoreManager` stores each chunk in its registry and BM25 index, writes manifest/chunk recovery data, and calls the vector store in batches. The vector store invokes the embedding model and persists vectors/metadata in PostgreSQL.
6. A user asks, “Where are the document embeddings stored?” The browser sends JSON to `POST /api/ask` with optional tuning values.
7. `RagService` searches the question embedding in pgvector and separately searches query terms in BM25. pgvector may find paraphrases; BM25 may find literal terms such as `pgvector`.
8. RRF combines the two ordered lists. The manager supplies any BM25-only chunk body from the registry. The final evidence score is checked against `minScore`.
9. If evidence is sufficient, the service numbers passages `[Context 1]`, `[Context 2]`, etc., and asks Gemini to answer with matching citations. The response includes the answer, source chunk IDs/excerpts, and latency metrics.
10. The browser formats the answer and source cards. Clicking a citation highlights its corresponding source card; citations are a UI mapping to returned sources, not a cryptographic proof that the model cited correctly.

## 13. Frontend behavior

The dashboard is one static HTML page at `src/main/resources/static/index.html`, served by Spring Boot. It uses browser `fetch` calls rather than a separate frontend build system.

* Drag-and-drop and file selection call the upload endpoint; `loadDocumentList` refreshes library cards.
* Document cards support single deletion and the page exposes a clear-all action.
* The question controls send `topK`, `minScore`, and dense `hybridWeight` as JSON. The visible sliders constrain the standard UI values, while the server independently validates API callers.
* The response renderer formats answer Markdown and displays returned citations/source excerpts and metrics. `escapeHtml` and `escapeJsString` are used around user- or document-derived text to reduce injection risk in generated HTML/handlers.
* The UI also contains sample-question helpers, upload progress/status, and model/library state displays.

The UI is a demonstration client. Server-side CORS is currently open, and the project has no user identity or per-document ownership model.

## 14. Build dependencies and why they are present

`pom.xml` uses Maven and pins Java release 17. Spring Boot parent manages compatible Spring dependency versions. Spring AI BOM aligns Spring AI modules.

* `spring-boot-starter-web`: embedded HTTP server, REST controllers, JSON, and multipart uploads.
* `spring-boot-starter-validation`: Jakarta bean validation for request DTOs.
* `spring-ai-starter-model-google-genai`: Gemini chat integration.
* `spring-ai-starter-model-google-genai-embedding`: Gemini embedding integration.
* `spring-ai-starter-vector-store-pgvector`: PostgreSQL-backed vector store and schema integration.
* PostgreSQL JDBC driver: runtime database connectivity.
* PDFBox: PDF text extraction.
* Apache POI OOXML: DOCX paragraphs and table extraction.
* Actuator: application health/management capabilities; only health/info are exposed in YAML.
* Spring Boot test starter: JUnit and Spring test dependencies.

The built-in browser UI does not require Node, npm, or a JavaScript bundler.

## 15. Configuration details and startup order

Spring reads `application.yml` and resolves `${ENV_VAR:default}` placeholders. Current defaults target a local PostgreSQL database, while Gemini needs `GEMINI_API_KEY`. The application can load a local `.env` into system properties as a convenience before Spring starts. The project root `.env` is ignored by `.gitignore`; `.env.example` contains placeholders and safe model defaults.

Important vector properties are `spring.ai.vectorstore.pgvector.initialize-schema`, `dimensions`, `distance-type`, `index-type`, and `max-document-batch-size`. `dimensions` must match the embedding output. `distance-type: COSINE_DISTANCE` controls nearest-neighbor distance. `index-type: NONE` avoids requesting an approximate index that cannot support the configured 3,072-dimensional `vector` type. `initialize-schema` allows Spring AI to create required tables/index structures; deployments with managed schemas may instead use explicit database migrations.

At startup, Spring constructs datasource, model, embedding, and vector-store beans. Then `VectorStoreManager.initialize` restores the manifest-backed lexical state. A healthy web process can still lack a usable Gemini key or database connection until those integrations are exercised; a production readiness check should test dependencies explicitly without exposing secrets.

## 16. Existing repository artifacts and how to treat them

The project directory also contains seminar documents, sample documents, Postman assets, Windows launch scripts, build output under `target`, and runtime data under `data`.

* `README.md` is the user-facing setup/API introduction.
* `docs/ARCHITECTURE.md`, `docs/PRODUCTION_VECTOR_STORE.md`, seminar script, abstract, viva questions, and demo checklist are supplementary seminar material.
* `sample-documents/` provide material for a demo; they do not change the application's retrieval logic.
* `postman/` contains request examples for exercising endpoints.
* `scripts/` contains Windows launch helpers.
* `target/` is generated Maven output and should not be edited as source.
* `data/` contains runtime persistence and may contain indexed document content; treat it as user data and avoid committing private uploads.

Some older package/architecture text describes a default in-memory or JSON-persisted vector store. The current `application.yml` selects PostgreSQL pgvector. The source code is authoritative: the manifest is local, BM25 is in memory and reconstructed from the manifest, and dense vectors are stored in PostgreSQL. Read older diagrams with that discrepancy in mind.

## 17. Presentation-ready concept explanations

### What is an embedding?

An embedding model maps text to a numeric vector. Semantically related passages are expected to be near one another under a chosen distance function. The vector is a learned representation, not a database of facts and not a direct explanation of why two passages match. At question time, the same embedding model maps the question into the same vector space, allowing nearest-neighbor lookup.

### Why chunk instead of embedding a whole file?

The retrieval unit needs to be small enough to isolate a useful fact but large enough to retain its explanation. Whole-file vectors blur topics; tiny fragments lose references and context. Overlap reduces boundary loss, and source metadata makes returned fragments traceable.

### Dense versus sparse retrieval?

Dense retrieval generalizes across wording: “where does it keep vectors?” can match “embeddings are stored in PostgreSQL.” Sparse retrieval is literal: `SPRING_DATASOURCE_URL`, `429`, or `similaritySearch` can be decisive exact terms. Hybrid search combines these strengths.

### What does RRF solve?

RRF resolves the incompatible scales of vector similarity and BM25 by combining ranks, not raw scores. A first-place result from each search receives a strong reciprocal-rank contribution. Its output is useful for ordering candidates; it should not be interpreted as a probability of correctness.

### What is grounding and what do citations mean here?

Grounding means placing retrieved passages in the model prompt and instructing the model to base its answer on them. The application returns the passages and asks the model to cite their numbers. The application does not currently parse the generated answer and prove that every claim has a valid citation. That is an important distinction when describing reliability.

### Why can answers still be wrong?

The parser can miss or distort content, chunk boundaries can separate context, retrieval can return irrelevant passages, model generation can misread evidence, or the model can emit a bad citation. A no-evidence threshold and grounded prompt reduce risk but do not eliminate it. Evaluate retrieval and generated answers separately.

## 18. Suggested study order

For a code-first study, follow this sequence:

1. `pom.xml` and `src/main/resources/application.yml`: understand dependencies and wiring.
2. `RagController` and model records: learn the API boundary and payloads.
3. `DocumentTextExtractor`: follow bytes into structured text.
4. `TextChunker` and chunk records: understand retrieval units and metadata.
5. `VectorStoreManager` and `Bm25Searcher`: follow how each index is populated, persisted, restored, and deleted.
6. `RagService.ingest`: connect parsing to dual indexing.
7. `RagService.ask` and `performHybridRetrieval`: understand retrieval, rank fusion, threshold, and references.
8. `generateWithModelFallback`: follow the final model call and failure behavior.
9. `RagController` response methods and `static/index.html`: see how results reach the user.
10. Tests and docs: compare intended behavior with actual cases covered and note stale descriptions.

At every step, ask four questions: What data enters this method? What structure does it return? Where is that structure stored or consumed next? What happens if this step fails? Answering those questions gives a complete mental model of the project.

## 19. Short oral explanation

“This is a Java Spring Boot RAG application. On upload, it extracts text and structure from supported files, splits sections into overlapping chunks, adds source context, and indexes each chunk in two ways: Gemini embeddings in PostgreSQL pgvector for semantic search and an in-memory BM25 index for exact keyword search. On a question, it retrieves candidates from both systems, merges their rankings with Reciprocal Rank Fusion, checks an evidence threshold, and sends the selected passages to Gemini with instructions to answer from the passages and cite them. The API returns the answer together with chunk-level source references and timing metrics. The main engineering tradeoffs are chunk size, retrieval quality, embedding cost, persistence consistency, and the current 3,072-dimensional vector configuration, which prevents standard pgvector HNSW/IVFFlat indexing.”

# Architecture and Technical Explanation — Upgraded Hybrid RAG

## High-Level Architecture Flow

```mermaid
flowchart TD
    subgraph Ingestion["1. Multi-Format Ingestion & Contextual Chunking"]
        A[PDF / DOCX / TXT / MD / CSV / JSON] --> B[Spring Boot Multipart Upload]
        B --> C[DocumentTextExtractor\nPage & Section Aware]
        C --> D[TextChunker\nContextual Enrichment Header]
        D --> E[Enriched Document Chunks]
    end

    subgraph Indexing["2. Dual-Engine Indexing & Persistence"]
        E --> F[Spring AI EmbeddingModel\nGemini Embedding]
        E --> G[Bm25Searcher\nLexical Inverted Index]
        F --> H[SimpleVectorStore\nDense Semantic Space]
        H -.-> I[VectorStoreManager\nFile Persistence: data/vector_store.json]
        E -.-> J[Document Manifest\ndata/documents_manifest.json]
    end

    subgraph Retrieval["3. Hybrid Retrieval with Reciprocal Rank Fusion (RRF)"]
        K[User Question] --> L[Dense Vector Search\nCosine Similarity]
        K --> M[Sparse Lexical Search\nBM25 Token Matching]
        H --> L
        G --> M
        L --> N[Dense Ranked Candidates]
        M --> O[Sparse Ranked Candidates]
        N & O --> P[Reciprocal Rank Fusion\nRRF Score Calculation]
        P --> Q[Top-k Grounded Chunks]
        Q --> R{Relevance >= Threshold?}
    end

    subgraph Generation["4. Grounded Citations & Observability"]
        R -- Yes --> S[Prompt Builder with\nNumbered Context Passages]
        S --> T[Gemini Chat Model\ngemini-2.5-flash]
        T --> U[Answer with Inline Citations [1], [2]]
        R -- No --> V[Safe Fallback Response\nZero Hallucination / Zero API Cost]
        U & V --> W[REST Response / Web Studio\nLatency Metrics & Source Cards]
    end
```

## Component Responsibilities

| Component | Responsibility |
|---|---|
| **Spring Boot 4** | Application lifecycle, REST endpoints, dependency injection, and configuration |
| **DocumentTextExtractor** | Multi-format parser with page awareness (PDFBox 3.0), Markdown table formatting (Apache POI), CSV key-value formatting, and SHA-256 deduplication |
| **TextChunker** | Semantic boundary-aware splitting (paragraphs, sentences) and Anthropic-style Contextual Chunk Enrichment (`[Document \| Section \| Page]`) |
| **VectorStoreManager** | Self-healing disk persistence (`data/vector_store.json`), document metadata registry (`data/documents_manifest.json`), deduplication, query caching, and document deletion |
| **Bm25Searcher** | In-memory Robertson-Sparck Jones BM25 inverted index for exact keyword, acronym, and technical identifier retrieval |
| **Hybrid RRF Engine** | Blends dense semantic cosine similarity with sparse lexical BM25 ranks via Reciprocal Rank Fusion: $RRF(d) = w_{dense} \cdot \frac{1}{60 + r_{dense}} + w_{sparse} \cdot \frac{1}{60 + r_{sparse}}$ |
| **ChatClient & Grounding** | Invokes Google Gemini with strictly constrained prompt enforcing verifiable inline citation markers (`[1]`, `[2]`) mapped to retrieved chunks |
| **RagController** | Exposes upload, query, document listing, single document deletion, full clear, and performance statistics |
| **Web Studio UI** | Single-page developer dashboard with drag-and-drop ingestion, document management, interactive citation linking, observability metrics, and dynamic tuning sliders |

---

## Key Technical Innovations in this Upgrade

### 1. Hybrid Search (Dense Vectors + Sparse BM25 via Reciprocal Rank Fusion)
Pure vector search can fail when queries include exact code symbols, method names (e.g. `similaritySearch`), acronyms (`RAG`, `BM25`), or configuration keys. Sparse lexical search excels at exact matches but fails on conceptual paraphrasing. Hybrid Search fuses both modalities using Reciprocal Rank Fusion (RRF), delivering superior retrieval precision across both natural language questions and technical queries.

### 2. Contextual Chunk Enrichment
Raw chunks often lose the broader context of what document or section they originated from. Our chunker prefixes each chunk with a structured breadcrumb:
`[Document: filename | Section: heading | Page: pageNumber]`
This ensures dense embedding vectors and BM25 tokenizers capture both section context and specific factual details.

### 3. Page-Aware PDF & Structural Extraction
- **PDFs**: Extracted page by page, tracking exact `pageNumber` so source citations can point the user to the exact physical page.
- **DOCX**: Word tables are converted to clean Markdown pipe tables (`| col1 | col2 |`) rather than unstructured text.
- **CSV**: Converted into structured key-value representations for each record (`Row 1: Header = Value`).

### 4. Zero-Docker Disk Persistence
To eliminate the pain point of losing all indexed vectors every time the application restarts, `VectorStoreManager` serializes the vector index and document manifest to `data/vector_store.json`. Vectors load automatically upon application boot, saving API embedding costs and providing immediate readiness.

### 5. Strict Hallucination Guardrails & Inline Citations
If the highest relevance score from hybrid retrieval falls below the configurable threshold (default 35%), the system answers immediately with an honest fallback message, saving Gemini API token quota and preventing hallucinations on out-of-domain queries. When answering, the prompt requires Gemini to place verifiable citation markers (`[1]`, `[2]`) corresponding to the retrieved context passages.

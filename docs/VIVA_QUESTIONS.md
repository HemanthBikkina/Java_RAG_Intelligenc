# Seminar Viva Questions and Answers

### 1. What is RAG?
Retrieval-Augmented Generation is an architecture that retrieves relevant external information and provides it as context to a generative language model.

### 2. Why do we need RAG?
It helps an LLM answer using domain-specific or changing documents without retraining the model.

### 3. What is an embedding?
A dense numerical vector that represents semantic information in text or other content.

### 4. What is a vector database?
A database or storage engine designed to store vectors and retrieve similar vectors efficiently.

### 5. What is chunking?
Splitting a large document into smaller text segments so retrieval can find focused passages.

### 6. Why do we use overlap?
Overlap preserves context across chunk boundaries.

### 7. What is the difference between an embedding model and a chat model?
An embedding model converts input into vectors. A chat model generates natural-language responses.

### 8. What is Spring AI?
A Spring ecosystem project that provides abstractions and integrations for AI models, embeddings, vector stores and AI application patterns.

### 9. What is Gemini used for in this project?
Gemini is used for embedding generation and final answer generation through Spring AI's Google GenAI integrations.

### 10. Does RAG train Gemini?
No. RAG retrieves external context and includes it in a prompt. It does not update the model's weights.

### 11. What happens if the answer is not in the document?
The system prompt instructs Gemini to say that the information was not found in uploaded documents. This reduces unsupported answers but cannot guarantee perfect behavior.

### 12. Why return sources?
Sources make the response easier to inspect and help users verify the retrieved evidence.

### 13. Why use an in-memory vector store?
It avoids a database installation for a small seminar demo. It is not persistent and is not intended for production.

### 14. What is pgvector?
An open-source PostgreSQL extension that adds vector storage and similarity search capabilities.

### 15. What is top-k?
The number of most relevant chunks returned by the retriever. This demo uses k = 4.

### 16. What is cosine similarity?
A measure of the angle between two vectors. It is commonly used to compare semantic embeddings.

### 17. What is hallucination?
A generated statement that is not supported by the available evidence or is factually incorrect.

### 18. How can RAG quality be evaluated?
Use retrieval precision/recall, MRR or nDCG, answer faithfulness, answer relevance, latency and cost.

### 19. What are the limitations of this project?
In-memory storage, no OCR, no authentication, no document-level access control and no formal evaluation harness.

### 20. What is the future scope?
Persistent vector storage, hybrid retrieval, reranking, OCR, role-based access, chat history, monitoring and evaluation.

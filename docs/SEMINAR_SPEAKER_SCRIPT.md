# Seminar Speaker Script (12–15 minutes)

## Opening (1 minute)

Good morning everyone. Today I am presenting **Java RAG Intelligence: Document Question Answering using Spring Boot, Spring AI and Google Gemini**.

Large language models can generate useful answers, but they may not know the latest or private information contained in our own documents. They can also produce answers that are not supported by a source. Retrieval-Augmented Generation, or RAG, addresses this by retrieving relevant information before generating an answer.

## Problem statement (1 minute)

Suppose an organization has hundreds of PDF manuals, policies and reports. A user needs an answer from those documents. Reading every document manually takes time. A normal chatbot may answer from general training knowledge rather than the organization's actual documents.

Our objective is to build a system that accepts documents, indexes their content, retrieves relevant passages for a question and generates an answer using those passages.

## What is RAG? (1.5 minutes)

RAG combines two ideas: retrieval and generation. Retrieval finds relevant information from a knowledge source. Generation uses a language model to produce a natural-language answer.

RAG does not retrain the language model. It supplies relevant external context at query time.

## Architecture (2 minutes)

Our project uses Java 17, Spring Boot, Spring AI, Google Gemini, PDFBox, Apache POI and a vector store.

Spring Boot exposes REST endpoints. The document extractor reads PDF, DOCX and text files. The chunker splits long content into smaller overlapping pieces. Spring AI's embedding integration converts chunks into vectors using Gemini. The vector store keeps the vectors and metadata.

When a user asks a question, the application embeds the query, performs similarity search, retrieves the top relevant chunks and sends those chunks plus the question to Gemini's chat model. The response includes source excerpts.

## Explain embeddings and chunking (1.5 minutes)

An embedding is a numerical representation of semantic meaning. Similar meanings are represented by vectors that are close under a similarity metric.

We split documents because an entire large document may be too long and too broad to retrieve precisely. This demo uses approximately 1,200-character chunks with 180 characters of overlap. These are starting values; the best values depend on the document type and evaluation results.

## Live demonstration (3 minutes)

1. Open the project UI at localhost port 8080.
2. Upload `rag-introduction.txt`.
3. Upload `java-spring-ai.txt`.
4. Ask: "What are the two major stages of a RAG workflow?"
5. Show the generated answer and source excerpts.
6. Ask: "Why is an in-memory vector store not suitable for production?"
7. Ask an unrelated question and show the system's not-found behavior.

Explain that the answer is generated from retrieved content, not by sending the entire original document every time.

## Benefits (1 minute)

RAG can connect LLMs to domain-specific knowledge, update knowledge without retraining, provide source references and reduce the chance of unsupported answers when retrieval and prompting are designed well.

## Limitations and future scope (1.5 minutes)

This demo uses an in-memory vector store, so indexed documents disappear after restart. Production requires a persistent vector database such as PostgreSQL with pgvector or Qdrant. Other improvements include OCR, hybrid search, reranking, authentication, document permissions, asynchronous ingestion, evaluation metrics and monitoring.

RAG does not guarantee zero hallucinations. We need to measure retrieval precision and answer faithfulness.

## Conclusion (30 seconds)

To conclude, this project demonstrates that Java can be used to build an end-to-end RAG application. Spring AI provides consistent abstractions for model and vector-store integration, while Gemini provides embedding and generation capabilities. Thank you. I am happy to answer your questions.

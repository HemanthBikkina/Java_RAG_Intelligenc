# Production Upgrade: Persistent Vector Storage

The seminar demo uses `SimpleVectorStore` in memory so it can run without Docker or a database. For a real application, use a persistent vector database.

## Recommended option: PostgreSQL + pgvector

PostgreSQL stores relational application data. The pgvector extension adds vector data types and similarity-search operators. Spring AI has a PGvector `VectorStore` integration.

Official documentation:
https://docs.spring.io/spring-ai/reference/api/vectordbs/pgvector.html

A production migration plan:

1. Add the Spring AI PGvector starter that matches the chosen Spring AI BOM.
2. Add the PostgreSQL JDBC driver.
3. Provision PostgreSQL with pgvector enabled.
4. Configure connection details using environment variables.
5. Configure the vector dimensions to match the embedding model output.
6. Enable schema initialization deliberately or manage schema through Flyway.
7. Replace the `SimpleVectorStore` bean with the auto-configured `PgVectorStore`.
8. Re-index every document using one consistent embedding model.
9. Add document IDs, tenant/user metadata filters, deletion and update workflows.
10. Back up the database and test restore procedures.

## Important model migration rule

Vectors from different embedding models or incompatible model configurations cannot safely be compared. If the embedding model changes, re-embed all stored documents and queries in the same vector space.

## Production concerns

- Persistent storage and backups.
- Tenant/document-level authorization filters.
- Secure upload validation and malware scanning.
- OCR for scanned PDFs.
- Document versioning and deletion.
- Asynchronous ingestion for large files.
- API rate limits, retries and timeouts.
- Retrieval evaluation and observability.
- Prompt injection defenses and untrusted document handling.
- Data retention and privacy review.

Do not switch to a different embedding model while retaining old vectors.

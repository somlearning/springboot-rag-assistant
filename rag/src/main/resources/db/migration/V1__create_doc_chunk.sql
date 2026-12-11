-- Phase 2: storage for chunks, their embeddings, and (for Phase 3) full-text search.

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE doc_chunk (
    id              TEXT PRIMARY KEY,               -- "<anchor>#<chunkIndex>", same as chunks.jsonl
    version         TEXT        NOT NULL,           -- "4.1.3"
    module_name          TEXT        NOT NULL,           -- "reference" / "how-to"
    source_path     TEXT        NOT NULL,
    page_title      TEXT        NOT NULL,
    section_title   TEXT        NOT NULL,
    breadcrumb      TEXT        NOT NULL,
    anchor          TEXT        NOT NULL,
    url             TEXT        NOT NULL,
    chunk_index     INT         NOT NULL,
    chunk_count     INT         NOT NULL,
    token_count     INT         NOT NULL,
    content         TEXT        NOT NULL,

    -- Hash of breadcrumb + content: if it hasn't changed, re-ingestion skips re-embedding (saves money)
    content_hash    TEXT        NOT NULL,

    -- Which model produced the vector: vectors from different models are NOT comparable
    embedding_model TEXT,
    embedding       vector(1024),                   -- NULL until embedded

    -- Phase 3 (hybrid search): Postgres keeps this column in sync automatically.
    -- Breadcrumb words weigh more (A) than body words (B).
    search_vector   tsvector GENERATED ALWAYS AS (
                        setweight(to_tsvector('english', breadcrumb), 'A') ||
                        setweight(to_tsvector('english', content), 'B')
                    ) STORED,

    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Approximate nearest-neighbour index for cosine similarity (semantic search)
CREATE INDEX doc_chunk_embedding_idx ON doc_chunk USING hnsw (embedding vector_cosine_ops);

-- Inverted index for full-text search (lexical search)
CREATE INDEX doc_chunk_search_idx ON doc_chunk USING gin (search_vector);

-- Version filter, for multi-version support later
CREATE INDEX doc_chunk_version_idx ON doc_chunk (version);

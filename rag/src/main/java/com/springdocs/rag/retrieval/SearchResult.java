package com.springdocs.rag.retrieval;

/**
 * One retrieved chunk.
 *
 * @param score cosine similarity (1.0 = identical meaning); higher is better
 */
public record SearchResult(String id,
                           String breadcrumb,
                           String url,
                           double score,
                           int tokenCount,
                           String content) {
}

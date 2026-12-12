package com.springdocs.rag.retrieval;

import com.springdocs.rag.embedding.CohereEmbeddingClient;
import com.springdocs.rag.embedding.VectorMath;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Semantic search: embed the question, then ask pgvector for the nearest chunks.
 *
 * "<=>" is pgvector's cosine DISTANCE (0 = same direction). Ordering by it with a LIMIT
 * lets Postgres use the HNSW index instead of comparing against every row.
 * Score shown to users = 1 - distance = cosine similarity.
 */
@Service
public class VectorSearchService {

    private final CohereEmbeddingClient embeddingClient;
    private final JdbcClient jdbc;
    private final String version;

    public VectorSearchService(CohereEmbeddingClient embeddingClient,
                               JdbcClient jdbc,
                               @Value("${rag.docs.version}") String version) {
        this.embeddingClient = embeddingClient;
        this.jdbc = jdbc;
        this.version = version;
    }

    public List<SearchResult> search(String question, int topK) {
        float[] queryVector = embeddingClient.embedQuery(question);     // input_type = search_query
        String vector = VectorMath.toPgVector(queryVector);

        return jdbc.sql("""
                SELECT id, breadcrumb, url, token_count, content,
                       1 - (embedding <=> CAST(:vector AS vector)) AS score
                FROM doc_chunk
                WHERE version = :version AND embedding IS NOT NULL
                ORDER BY embedding <=> CAST(:vector AS vector)
                LIMIT :topK
                """)
            .param("vector", vector)
            .param("version", version)
            .param("topK", topK)
            .query((rs, rowNum) -> new SearchResult(
                    rs.getString("id"),
                    rs.getString("breadcrumb"),
                    rs.getString("url"),
                    rs.getDouble("score"),
                    rs.getInt("token_count"),
                    rs.getString("content")))
            .list();
    }
}

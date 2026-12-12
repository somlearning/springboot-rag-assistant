package com.springdocs.rag.store;

import com.springdocs.rag.embedding.VectorMath;
import com.springdocs.rag.ingestion.chunker.Chunk;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * All SQL for the doc_chunk table, using Spring's JdbcClient (plain SQL, no ORM).
 * Vectors are sent as pgvector's text format "[0.1,0.2,...]" and cast in SQL, so no extra library is needed.
 */
@Repository
public class ChunkRepository {

    private final JdbcClient jdbc;

    public ChunkRepository(JdbcClient jdbc) {               // JdbcClient is auto-configured by spring-boot-starter-jdbc
        this.jdbc = jdbc;
    }

    /** id -> content_hash for every chunk of this version that already has an embedding. */
    public Map<String, String> findHashes(String version) {
        Map<String, String> hashes = new HashMap<>();
        jdbc.sql("SELECT id, content_hash FROM doc_chunk WHERE version = :version AND embedding IS NOT NULL")
            .param("version", version)
            .query((RowCallbackHandler) rs -> hashes.put(rs.getString("id"), rs.getString("content_hash")));
        return hashes;
    }

    /**
     * Inserts or updates one batch of chunks with their vectors, in ONE transaction:
     * either the whole batch is saved or none of it is.
     */
    @Transactional
    public void upsertBatch(List<Chunk> chunks, List<float[]> vectors, Map<String, String> hashes, String model) {
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            jdbc.sql("""
                    INSERT INTO doc_chunk (id, version, module_name, source_path, page_title, section_title, breadcrumb,
                                           anchor, url, chunk_index, chunk_count, token_count, content,
                                           content_hash, embedding_model, embedding, updated_at)
                    VALUES (:id, :version, :module_name, :sourcePath, :pageTitle, :sectionTitle, :breadcrumb,
                            :anchor, :url, :chunkIndex, :chunkCount, :tokenCount, :content,
                            :contentHash, :model, CAST(:embedding AS vector), now())
                    ON CONFLICT (id) DO UPDATE SET
                        version = EXCLUDED.version,           module_name = EXCLUDED.module_name,
                        source_path = EXCLUDED.source_path,   page_title = EXCLUDED.page_title,
                        section_title = EXCLUDED.section_title, breadcrumb = EXCLUDED.breadcrumb,
                        anchor = EXCLUDED.anchor,             url = EXCLUDED.url,
                        chunk_index = EXCLUDED.chunk_index,   chunk_count = EXCLUDED.chunk_count,
                        token_count = EXCLUDED.token_count,   content = EXCLUDED.content,
                        content_hash = EXCLUDED.content_hash, embedding_model = EXCLUDED.embedding_model,
                        embedding = EXCLUDED.embedding,       updated_at = now()
                    """)
                .param("id", c.id())
                .param("version", c.version())
                .param("module_name", c.module())
                .param("sourcePath", c.sourcePath())
                .param("pageTitle", c.pageTitle())
                .param("sectionTitle", c.sectionTitle())
                .param("breadcrumb", c.breadcrumb())
                .param("anchor", c.anchor())
                .param("url", c.url())
                .param("chunkIndex", c.chunkIndex())
                .param("chunkCount", c.chunkCount())
                .param("tokenCount", c.tokenCount())
                .param("content", c.text())
                .param("contentHash", hashes.get(c.id()))
                .param("model", model)
                .param("embedding", VectorMath.toPgVector(vectors.get(i)))
                .update();
        }
    }

    /** Removes chunks of this version that no longer exist in the docs (e.g. a section was deleted or re-split). */
    public int deleteAllExcept(String version, Collection<String> keepIds) {
        if (keepIds.isEmpty()) {
            return 0;                                           // safety: never wipe a whole version by accident
        }
        return jdbc.sql("DELETE FROM doc_chunk WHERE version = :version AND id NOT IN (:ids)")
                   .param("version", version)
                   .param("ids", keepIds)                   // JdbcClient expands a collection into (?, ?, ...)
                   .update();
    }

    /** Total rows and rows with an embedding, for a quick sanity check. */
    public String stats() {
        return jdbc.sql("SELECT count(*) || ' rows, ' || count(embedding) || ' with embeddings' FROM doc_chunk")
                   .query(String.class)
                   .single();
    }
}

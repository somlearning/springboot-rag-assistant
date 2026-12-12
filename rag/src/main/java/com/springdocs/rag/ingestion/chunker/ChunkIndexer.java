package com.springdocs.rag.ingestion.chunker;

import com.springdocs.rag.embedding.CohereEmbeddingClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Embeds chunks and stores them, re-embedding ONLY what changed.
 *
 *  1. Hash every chunk (model + dimension + all chunk fields).
 *  2. Compare with the hashes already in the database: equal hash = nothing to do (no API call, no cost).
 *  3. Embed the changed/new chunks 96 at a time, and save each batch right away,
 *     so a failure halfway through keeps the progress: the next run continues where it stopped.
 *  4. Delete rows for chunks that no longer exist.
 */
@Component
public class ChunkIndexer {

    private static final Logger log = LoggerFactory.getLogger(ChunkIndexer.class);
    private static final int BATCH_SIZE = 96;                  // Cohere's max texts per call

    private final ChunkRepository repository;
    private final CohereEmbeddingClient embeddingClient;

    public ChunkIndexer(ChunkRepository repository, CohereEmbeddingClient embeddingClient) {
        this.repository = repository;
        this.embeddingClient = embeddingClient;
    }

    public record IndexResult(int total, int unchanged, int embedded, int deleted) {
    }

    public IndexResult index(List<Chunk> chunks) {
        if (chunks.isEmpty()) {
            return new IndexResult(0, 0, 0, 0);
        }
        String version = chunks.get(0).version();
        String model = embeddingClient.documentModel();

        // 1 + 2: find what changed
        Map<String, String> stored = repository.findHashes(version);
        Map<String, String> hashes = new HashMap<>();
        List<Chunk> toEmbed = new ArrayList<>();
        Set<String> currentIds = new HashSet<>();
        for (Chunk chunk : chunks) {
            String hash = hash(model + "|" + embeddingClient.dimension() + "|" + chunk);  // record toString() = all fields
            hashes.put(chunk.id(), hash);
            currentIds.add(chunk.id());
            if (!hash.equals(stored.get(chunk.id()))) {
                toEmbed.add(chunk);
            }
        }
        if (currentIds.size() != chunks.size()) {
            throw new IllegalStateException("Duplicate chunk ids: fix ChunkFactory before storing");
        }
        log.info("{} chunks: {} unchanged, {} to embed with {}",
                chunks.size(), chunks.size() - toEmbed.size(), toEmbed.size(), model);

        // 3: embed + save, batch by batch
        for (int from = 0; from < toEmbed.size(); from += BATCH_SIZE) {
            List<Chunk> batch = toEmbed.subList(from, Math.min(from + BATCH_SIZE, toEmbed.size()));
            List<float[]> vectors = embeddingClient.embedDocuments(batch.stream().map(Chunk::embeddingText).toList());
            repository.upsertBatch(batch, vectors, hashes, model);    // HTTP call is done BEFORE the DB transaction
            log.info("Stored {}/{}", from + batch.size(), toEmbed.size());
        }

        // 4: remove chunks that disappeared from the docs
        int deleted = repository.deleteAllExcept(version, currentIds);

        log.info("Database now: {}", repository.stats());
        return new IndexResult(chunks.size(), chunks.size() - toEmbed.size(), toEmbed.size(), deleted);
    }

    private static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);   // never happens on a standard JVM
        }
    }
}

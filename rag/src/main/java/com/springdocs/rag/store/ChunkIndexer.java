package com.springdocs.rag.store;

import com.springdocs.rag.embedding.CohereEmbeddingClient;
import com.springdocs.rag.ingestion.chunker.Chunk;
import com.springdocs.rag.ingestion.chunker.Chunker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
 *
 * Throttling: Cohere limits both INPUTS per minute (2,000) and, for trial keys, TOKENS per minute
 * (100,000). We count both in the current 60-second window and pause before a batch that would exceed
 * either limit. Batches are also capped by tokens, so one batch can never exceed a minute's budget.
 * Token counts are estimates (characters / 4), so the defaults keep a wide safety margin.
 */
@Component
public class ChunkIndexer {

    private static final Logger log = LoggerFactory.getLogger(ChunkIndexer.class);
    private static final int BATCH_SIZE = 96;                  // Cohere's max texts per call

    private final ChunkRepository repository;
    private final CohereEmbeddingClient embeddingClient;
    //to handle toomany requests error from cohere api
    private final int maxInputsPerMinute;
    private final int maxTokensPerMinute;
    private final int maxTokensPerBatch;

    // current rate-limit window
    private long windowStart = 0;
    private int inputsInWindow = 0;
    private int tokensInWindow = 0;

    public ChunkIndexer(ChunkRepository repository,
                        CohereEmbeddingClient embeddingClient,
                        @Value("${rag.cohere.max-inputs-per-minute:1500}") int maxInputsPerMinute,
                        @Value("${rag.cohere.max-tokens-per-minute:60000}") int maxTokensPerMinute,
                        @Value("${rag.cohere.max-tokens-per-batch:20000}") int maxTokensPerBatch) {
        this.repository = repository;
        this.embeddingClient = embeddingClient;
        this.maxInputsPerMinute = maxInputsPerMinute;
        this.maxTokensPerMinute = maxTokensPerMinute;
        this.maxTokensPerBatch = Math.min(maxTokensPerBatch, maxTokensPerMinute);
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

        // 3: embed + save, batch by batch (batches limited by count AND by tokens)
        int done = 0;
        for (List<Chunk> batch : batches(toEmbed)) {
            int batchTokens = batch.stream().mapToInt(c -> Chunker.estimateTokens(c.embeddingText())).sum();
            throttle(batch.size(), batchTokens);
            List<float[]> vectors = embeddingClient.embedDocuments(batch.stream().map(Chunk::embeddingText).toList());
            repository.upsertBatch(batch, vectors, hashes, model);    // HTTP call is done BEFORE the DB transaction
            done += batch.size();
            log.info("Stored {}/{} (batch of {}, ~{} tokens)", done, toEmbed.size(), batch.size(), batchTokens);
        }

        // 4: remove chunks that disappeared from the docs
        int deleted = repository.deleteAllExcept(version, currentIds);

        log.info("Database now: {}", repository.stats());
        return new IndexResult(chunks.size(), chunks.size() - toEmbed.size(), toEmbed.size(), deleted);
    }

    /** Groups chunks into batches of at most 96 inputs and at most maxTokensPerBatch estimated tokens. */
    private List<List<Chunk>> batches(List<Chunk> chunks) {
        List<List<Chunk>> batches = new ArrayList<>();
        List<Chunk> current = new ArrayList<>();
        int currentTokens = 0;
        for (Chunk chunk : chunks) {
            int tokens = Chunker.estimateTokens(chunk.embeddingText());
            if (!current.isEmpty() && (current.size() == BATCH_SIZE || currentTokens + tokens > maxTokensPerBatch)) {
                batches.add(current);
                current = new ArrayList<>();
                currentTokens = 0;
            }
            current.add(chunk);                                    // a single oversized chunk still gets its own batch
            currentTokens += tokens;
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    /** Waits for the next minute window if this batch would exceed the per-minute input or token limit. */
    private void throttle(int inputs, int tokens) {
        long now = System.currentTimeMillis();
        if (now - windowStart >= 60_000) {                         // a new window has started
            windowStart = now;
            inputsInWindow = 0;
            tokensInWindow = 0;
        }
        boolean tooManyInputs = inputsInWindow + inputs > maxInputsPerMinute;
        boolean tooManyTokens = tokensInWindow + tokens > maxTokensPerMinute;
        if ((tooManyInputs || tooManyTokens) && inputsInWindow > 0) {
            long wait = 60_000 - (now - windowStart) + 2_000;     // until the window resets, plus 2 s of margin
            log.info("Throttling: ~{} tokens / {} inputs sent this minute, waiting {} s",
                    tokensInWindow, inputsInWindow, wait / 1000);
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while throttling", e);
            }
            windowStart = System.currentTimeMillis();
            inputsInWindow = 0;
            tokensInWindow = 0;
        }
        inputsInWindow += inputs;
        tokensInWindow += tokens;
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

package com.springdocs.rag.embedding;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Calls Cohere's Embed API (POST /v2/embed) with Spring's RestClient.
 *
 * Key ideas:
 *  - Documents and questions are embedded DIFFERENTLY: input_type "search_document" vs "search_query".
 *  - Cohere accepts at most 96 texts per call, so documents are sent in batches.
 *  - Embed 5 Pro and Fast share one embedding space: index with Pro (quality), query with Fast (speed).
 *  - truncate=NONE: an over-long input fails loudly instead of being silently cut.
 *  - Rate limits (429) and server errors (5xx) are retried: honour Retry-After if Cohere sends it,
 *    otherwise exponential backoff 5s, 10s, 20s, 40s, 60s (a per-MINUTE limit needs waits that long).
 */
@Component
public class CohereEmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(CohereEmbeddingClient.class);
    private static final int MAX_TEXTS_PER_CALL = 96;
    private static final int MAX_ATTEMPTS = 6;
    private static final long MAX_WAIT_MILLIS = 60_000;

    private final RestClient restClient;
    private final String apiKey;
    private final String documentModel;
    private final String queryModel;
    private final int dimension;

    public CohereEmbeddingClient(RestClient.Builder builder,
                                 @Value("${rag.cohere.api-key:}") String apiKey,
                                 @Value("${rag.cohere.base-url:https://api.cohere.com}") String baseUrl,
                                 @Value("${rag.cohere.document-model}") String documentModel,
                                 @Value("${rag.cohere.query-model}") String queryModel,
                                 @Value("${rag.cohere.dimension}") int dimension) {
        this.apiKey = apiKey;
        this.documentModel = documentModel;
        this.queryModel = queryModel;
        this.dimension = dimension;
        this.restClient = builder
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader("X-Client-Name", "springdocs-rag")
                .build();
    }

    public String documentModel() {
        return documentModel;
    }

    public int dimension() {
        return dimension;
    }

    /** Embeds chunks for storage. Splits into batches of 96 and returns one vector per text, same order. */
    public List<float[]> embedDocuments(List<String> texts) {
        List<float[]> vectors = new ArrayList<>(texts.size());
        long billedTokens = 0;
        for (int from = 0; from < texts.size(); from += MAX_TEXTS_PER_CALL) {
            List<String> batch = texts.subList(from, Math.min(from + MAX_TEXTS_PER_CALL, texts.size()));
            EmbedResponse response = callWithRetry(new EmbedRequest(
                    documentModel, batch, "search_document", List.of("float"), dimension, "NONE"));
            vectors.addAll(validated(response, batch.size()));
            billedTokens += response.billedTokens();
            log.info("Embedded {}/{} texts", Math.min(from + MAX_TEXTS_PER_CALL, texts.size()), texts.size());
        }
        log.info("Embedding done: {} texts, {} billed input tokens", texts.size(), billedTokens);
        return vectors;
    }

    /** Embeds a user question at search time. */
    public float[] embedQuery(String question) {
        EmbedResponse response = callWithRetry(new EmbedRequest(
                queryModel, List.of(question), "search_query", List.of("float"), dimension, "NONE"));
        return validated(response, 1).get(0);
    }

    private EmbedResponse callWithRetry(EmbedRequest request) {
        if (apiKey.isBlank()) {
            throw new IllegalStateException("COHERE_API_KEY is not set: add it to .env or your environment");
        }
        long waitMillis = 5_000;
        for (int attempt = 1; ; attempt++) {
            try {
                return restClient.post()
                        .uri("/v2/embed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(EmbedResponse.class);
            } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException e) {
                if (attempt == MAX_ATTEMPTS) {
                    throw new IllegalStateException("Cohere still failing after " + MAX_ATTEMPTS + " attempts ("
                            + e.getStatusCode() + "): " + e.getResponseBodyAsString(), e);
                }
                long wait = retryAfterMillis(e).orElse(waitMillis);
                log.warn("Cohere returned {} (attempt {}/{}), retrying in {} s. Cohere says: {}",
                        e.getStatusCode(), attempt, MAX_ATTEMPTS, wait / 1000, e.getResponseBodyAsString());
                sleep(wait);
                waitMillis = Math.min(waitMillis * 2, MAX_WAIT_MILLIS);
            } catch (HttpClientErrorException e) {
                // 400/401/403...: retrying won't help, show Cohere's explanation
                throw new IllegalStateException("Cohere rejected the request (" + e.getStatusCode() + "): "
                        + e.getResponseBodyAsString(), e);
            }
        }
    }

    /** If the server says how long to wait (Retry-After: seconds), do exactly that. */
    private static java.util.Optional<Long> retryAfterMillis(org.springframework.web.client.RestClientResponseException e) {
        HttpHeaders headers = e.getResponseHeaders();
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(Math.min(Long.parseLong(value.trim()) * 1000, MAX_WAIT_MILLIS));
        } catch (NumberFormatException ignored) {
            return java.util.Optional.empty();              // it can also be a date; then use our own backoff
        }
    }

    /** Never trust a response blindly: one vector per input, each with the dimension we asked for. */
    private List<float[]> validated(EmbedResponse response, int expectedCount) {
        if (response == null || response.embeddings() == null || response.embeddings().floats() == null) {
            throw new IllegalStateException("Cohere response has no float embeddings");
        }
        List<float[]> vectors = response.embeddings().floats();
        if (vectors.size() != expectedCount) {
            throw new IllegalStateException("Expected " + expectedCount + " vectors, got " + vectors.size());
        }
        for (float[] vector : vectors) {
            if (vector.length != dimension) {
                throw new IllegalStateException("Expected dimension " + dimension + ", got " + vector.length);
            }
        }
        return vectors;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to retry", e);
        }
    }

    // ---- JSON shapes. Jackson 3 still uses the com.fasterxml.jackson.annotation package for annotations. ----

    record EmbedRequest(String model,
                        List<String> texts,
                        @JsonProperty("input_type") String inputType,
                        @JsonProperty("embedding_types") List<String> embeddingTypes,
                        @JsonProperty("output_dimension") int outputDimension,
                        String truncate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EmbedResponse(String id, Embeddings embeddings, Meta meta) {

        long billedTokens() {
            return meta == null || meta.billedUnits() == null ? 0 : meta.billedUnits().inputTokens();
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Embeddings(@JsonProperty("float") List<float[]> floats) {   // "float" is a Java keyword, hence the rename
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Meta(@JsonProperty("billed_units") BilledUnits billedUnits) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record BilledUnits(@JsonProperty("input_tokens") long inputTokens) {
        }
    }
}

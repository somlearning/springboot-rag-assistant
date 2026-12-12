package com.springdocs.rag.generation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Cohere Chat API v2 (POST /v2/chat). Active when rag.llm.provider=cohere, and the DEFAULT when not set.
 *
 *  - Uses the same trial key as the embeddings: free, 20 requests/minute on Command models,
 *    and every question counts toward the trial's 1,000 calls/month (shared with embeddings).
 *  - Reasoning models such as Command A+ may return a "thinking" block before the "text" block:
 *    select blocks by type.
 *  - Cohere also has a built-in RAG mode (a "documents" parameter with its own citations). We deliberately
 *    send the SAME prompt to every provider instead, so answers can be compared fairly with the eval set.
 */
@Component
@ConditionalOnProperty(name = "rag.llm.provider", havingValue = "cohere", matchIfMissing = true)
public class CohereChatClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(CohereChatClient.class);

    private final RestClient restClient;
    private final String apiKey;
    private final String model;
    private final int maxTokens;

    public CohereChatClient(RestClient.Builder builder,
                            @Value("${rag.cohere.api-key:}") String apiKey,
                            @Value("${rag.cohere.base-url:https://api.cohere.com}") String baseUrl,
                            @Value("${rag.cohere.chat-model:command-a-plus-05-2026}") String model,
                            @Value("${rag.cohere.chat-max-tokens:4096}") int maxTokens) {
        this.apiKey = apiKey;
        this.model = model;
        this.maxTokens = maxTokens;
        this.restClient = builder
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader("X-Client-Name", "springdocs-rag")
                .build();
    }

    @Override
    public String provider() {
        return "cohere";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public Completion complete(String systemPrompt, String userMessage) {
        if (apiKey.isBlank()) {
            throw new IllegalStateException("COHERE_API_KEY is not set: add it to .env or your environment");
        }
        ChatRequest request = new ChatRequest(model,
                List.of(new Message("system", systemPrompt), new Message("user", userMessage)),
                false, maxTokens);

        ChatResponse response = RetryingCall.execute("cohere", 4, 5_000, () ->
                restClient.post()
                        .uri("/v2/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(ChatResponse.class));

        String text = response.message() == null || response.message().content() == null ? ""
                : response.message().content().stream()
                        .filter(block -> "text".equals(block.type()))
                        .map(ContentBlock::text)
                        .collect(Collectors.joining());

        if ("MAX_TOKENS".equals(response.finishReason())) {
            log.warn("Cohere's answer was cut off at max_tokens={}: raise rag.cohere.chat-max-tokens", maxTokens);
        }
        return new Completion(text, response.finishReason(), response.inputTokens(), response.outputTokens());
    }

    // ---- JSON shapes ----

    record ChatRequest(String model, List<Message> messages, boolean stream,
                       @JsonProperty("max_tokens") int maxTokens) {
    }

    record Message(String role, String content) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(String id,
                        @JsonProperty("finish_reason") String finishReason,
                        AssistantMessage message,
                        Usage usage) {

        int inputTokens() {
            return usage == null ? 0 : usage.best().inputTokens();
        }

        int outputTokens() {
            return usage == null ? 0 : usage.best().outputTokens();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AssistantMessage(String role, List<ContentBlock> content) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ContentBlock(String type, String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(@JsonProperty("billed_units") Tokens billedUnits, Tokens tokens) {
        Tokens best() {                                   // actual token counts if present, else billed units
            if (tokens != null) return tokens;
            return billedUnits != null ? billedUnits : new Tokens(0, 0);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Tokens(@JsonProperty("input_tokens") int inputTokens, @JsonProperty("output_tokens") int outputTokens) {
    }
}

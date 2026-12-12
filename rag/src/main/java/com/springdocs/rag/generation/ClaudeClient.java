package com.springdocs.rag.generation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Claude Messages API (POST /v1/messages). Active when rag.llm.provider=claude.
 *
 *  - anthropic-version 2026-10-21 is the recommended version; it rejects temperature/top_p/top_k, so we don't send them.
 *  - max_tokens is required. Claude 5.5 models think by default and thinking tokens count toward it.
 *  - The response can contain "thinking" blocks before "text" blocks: select blocks by TYPE, never by position.
 *  - Needs a Claude Console API key (separate from a claude.ai chat subscription).
 */
@Component
@ConditionalOnProperty(name = "rag.llm.provider", havingValue = "claude")
public class ClaudeClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(ClaudeClient.class);
    private static final String API_VERSION = "2026-10-21";

    private final RestClient restClient;
    private final String apiKey;
    private final String model;
    private final int maxTokens;
    private final String effort;

    public ClaudeClient(RestClient.Builder builder,
                        @Value("${rag.claude.api-key:}") String apiKey,
                        @Value("${rag.claude.base-url:https://api.anthropic.com}") String baseUrl,
                        @Value("${rag.claude.model:claude-sonnet-5-5}") String model,
                        @Value("${rag.claude.max-tokens:4096}") int maxTokens,
                        @Value("${rag.claude.effort:low}") String effort) {
        this.apiKey = apiKey;
        this.model = model;
        this.maxTokens = maxTokens;
        this.effort = effort;
        this.restClient = builder
                .baseUrl(baseUrl)
                .defaultHeader("x-api-key", apiKey)
                .defaultHeader("anthropic-version", API_VERSION)
                .build();
    }

    @Override
    public String provider() {
        return "claude";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public Completion complete(String systemPrompt, String userMessage) {
        if (apiKey.isBlank()) {
            throw new IllegalStateException("ANTHROPIC_API_KEY is not set: add it to .env or your environment");
        }
        MessagesRequest request = new MessagesRequest(model, maxTokens, systemPrompt,
                List.of(new Message("user", userMessage)), new OutputConfig(effort));

        MessagesResponse response = RetryingCall.execute("claude", 4, 2_000, () ->
                restClient.post()
                        .uri("/v1/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(MessagesResponse.class));

        String text = response.content() == null ? "" : response.content().stream()
                .filter(block -> "text".equals(block.type()))          // skip thinking blocks
                .map(ContentBlock::text)
                .collect(Collectors.joining());

        if ("max_tokens".equals(response.stopReason())) {
            log.warn("Claude's answer was cut off at max_tokens={}: raise rag.claude.max-tokens", maxTokens);
        }
        Usage usage = response.usage() == null ? new Usage(0, 0) : response.usage();
        return new Completion(text, response.stopReason(), usage.inputTokens(), usage.outputTokens());
    }

    // ---- JSON shapes ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MessagesRequest(String model,
                           @JsonProperty("max_tokens") int maxTokens,
                           String system,
                           List<Message> messages,
                           @JsonProperty("output_config") OutputConfig outputConfig) {
    }

    record Message(String role, String content) {
    }

    record OutputConfig(String effort) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MessagesResponse(String id, List<ContentBlock> content,
                            @JsonProperty("stop_reason") String stopReason, Usage usage) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ContentBlock(String type, String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(@JsonProperty("input_tokens") int inputTokens, @JsonProperty("output_tokens") int outputTokens) {
    }
}

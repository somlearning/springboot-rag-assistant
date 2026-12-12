package com.springdocs.rag.generation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * Local model via Ollama's NATIVE chat API (POST /api/chat). Active when rag.llm.provider=ollama.
 *
 * The big gotcha: Ollama's default context window is small (often 4,096 tokens), and a longer prompt is
 * NOT rejected: it is silently cut, usually dropping the START of the prompt — our system prompt with the
 * grounding rules. Our prompt (rules + 6 chunks) can be several thousand tokens, so:
 *   - we set options.num_ctx explicitly (only the native /api/chat honours it, not the OpenAI-compatible /v1)
 *   - we warn if the prompt used (almost) the whole window, which means it was probably truncated
 * No API key, no cost, no rate limits — but slower and weaker than hosted models on a typical laptop.
 */
@Component
@ConditionalOnProperty(name = "rag.llm.provider", havingValue = "ollama")
public class OllamaClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(OllamaClient.class);

    private final RestClient restClient;
    private final String model;
    private final int numCtx;
    private final int maxTokens;

    public OllamaClient(RestClient.Builder builder,
                        @Value("${rag.ollama.base-url:http://localhost:11434}") String baseUrl,
                        @Value("${rag.ollama.model:qwen3:8b}") String model,
                        @Value("${rag.ollama.num-ctx:16384}") int numCtx,
                        @Value("${rag.ollama.max-tokens:2048}") int maxTokens) {
        this.model = model;
        this.numCtx = numCtx;
        this.maxTokens = maxTokens;
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    @Override
    public String provider() {
        return "ollama";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public Completion complete(String systemPrompt, String userMessage) {
        ChatRequest request = new ChatRequest(model,
                List.of(new Message("system", systemPrompt), new Message("user", userMessage)),
                false,
                new Options(numCtx, maxTokens));

        ChatResponse response = RetryingCall.execute("ollama", 2, 2_000, () ->
                restClient.post()
                        .uri("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(ChatResponse.class));

        int promptTokens = response.promptEvalCount();
        if (promptTokens >= numCtx - 16) {
            log.warn("Prompt used {} of {} context tokens: it was probably TRUNCATED. Raise rag.ollama.num-ctx",
                    promptTokens, numCtx);
        }
        // Thinking models return their reasoning in message.thinking; message.content is the answer only
        String text = response.message() == null || response.message().content() == null
                ? "" : response.message().content();
        return new Completion(text.strip(), response.doneReason(), promptTokens, response.evalCount());
    }

    // ---- JSON shapes ----

    record ChatRequest(String model, List<Message> messages, boolean stream, Options options) {
    }

    record Message(String role, String content) {
    }

    record Options(@JsonProperty("num_ctx") int numCtx,
                   @JsonProperty("num_predict") int numPredict) {        // num_predict = max output tokens
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(String model,
                        AssistantMessage message,
                        @JsonProperty("done_reason") String doneReason,
                        @JsonProperty("prompt_eval_count") int promptEvalCount,
                        @JsonProperty("eval_count") int evalCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AssistantMessage(String role, String content) {
    }
}

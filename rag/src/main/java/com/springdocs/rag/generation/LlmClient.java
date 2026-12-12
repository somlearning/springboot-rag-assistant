package com.springdocs.rag.generation;

/**
 * Any LLM that can answer "system prompt + user message -> text".
 *
 * Exactly ONE implementation is active, chosen by rag.llm.provider in application.yml:
 *   cohere (default) | claude | ollama
 * Each implementation carries @ConditionalOnProperty, so Spring creates only the selected one,
 * and AnswerService simply asks for "an LlmClient".
 */
public interface LlmClient {

    /** "cohere", "claude" or "ollama" */
    String provider();

    /** The model name, e.g. "claude-sonnet-5-5" */
    String model();

    Completion complete(String systemPrompt, String userMessage);
}

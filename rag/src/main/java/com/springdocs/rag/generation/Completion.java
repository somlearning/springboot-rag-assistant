package com.springdocs.rag.generation;

/** The provider-independent result of one LLM call. */
public record Completion(String text, String stopReason, int inputTokens, int outputTokens) {
}

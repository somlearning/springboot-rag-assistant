package com.springdocs.rag.generation;

import java.util.List;

/**
 * What /api/ask returns.
 *
 * @param answer    Claude's answer, with [n] citation markers
 * @param sources   the retrieved chunks, numbered like in the prompt; cited = the answer references it
 * @param provider  which LLM answered: cohere / claude / ollama
 * @param latencyMs total time: retrieval + generation
 */
public record AskResponse(String question,
                          String answer,
                          List<Source> sources,
                          String provider,
                          String model,
                          int inputTokens,
                          int outputTokens,
                          long latencyMs) {

    public record Source(int number, String breadcrumb, String url, double score, boolean cited) {
    }
}

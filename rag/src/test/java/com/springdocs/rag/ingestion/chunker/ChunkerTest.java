package com.springdocs.rag.ingestion.chunker;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkerTest {

    // maxTokens = 100 (~400 chars), overlap only for blocks up to 30 tokens (~120 chars)
    private final com.example.springdocsrag.ingestion.Chunker chunker = new com.example.springdocsrag.ingestion.Chunker(100, 30);

    private static String words(int tokens) {
        return "x".repeat(tokens * 4);                       // estimateTokens = chars / 4
    }

    @Test
    void smallSectionStaysOneChunk() {
        List<List<String>> chunks = chunker.split(List.of(words(20), words(30)));
        assertThat(chunks).hasSize(1);
    }

    @Test
    void longSectionSplitsBetweenBlocksWithOverlap() {
        String shortProse = words(20);
        List<List<String>> chunks = chunker.split(List.of(words(60), shortProse, words(60)));

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0)).containsExactly(words(60), shortProse);
        assertThat(chunks.get(1)).containsExactly(shortProse, words(60));   // short prose carried over as overlap
    }

    @Test
    void codeBlockIsNeverSplitOrDuplicated() {
        String bigCode = "```java\n" + words(300) + "\n```";
        List<List<String>> chunks = chunker.split(List.of(words(60), bigCode, words(20)));

        // [prose] | [big code, alone and oversized] | [prose]
        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(1)).containsExactly(bigCode);                    // whole, in its own chunk
        assertThat(chunks.stream().flatMap(List::stream).filter(bigCode::equals)).hasSize(1);
    }

    @Test
    void noteStaysWithThePreviousBlock() {
        String note = "NOTE: " + words(40);
        List<List<String>> chunks = chunker.split(List.of(words(80), note));
        assertThat(chunks).hasSize(1);                                         // 80 + 41 > 100, but <= 150: glued
    }

    // TODO (your turn): a block ending with ":" followed by a code block should stay together
}

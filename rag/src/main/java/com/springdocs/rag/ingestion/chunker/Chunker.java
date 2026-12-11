package com.springdocs.rag.ingestion.chunker;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Groups a section's blocks into chunks of about maxTokens.
 *
 * Rules:
 *  1. A section that fits in maxTokens stays ONE chunk.
 *  2. Otherwise split BETWEEN blocks, never inside one: a big code block stays whole.
 *  3. "Glue": don't split right before a block that belongs to the previous one
 *     (a NOTE/TIP/WARNING, or anything after a line ending in ":" like "as the following example shows:"),
 *     unless that would exceed the hard limit (1.5 x maxTokens).
 *  4. Overlap: a new chunk starts with the last block of the previous chunk, if that block is short prose.
 *
 * Pure logic, no Spring or AsciidoctorJ types in the method signatures, so it is easy to unit test.
 */
@Component
public class Chunker {

    private static final Pattern ADMONITION = Pattern.compile("^(NOTE|TIP|IMPORTANT|WARNING|CAUTION): ");

    private final int maxTokens;
    private final int hardMaxTokens;
    private final int overlapMaxTokens;

    public Chunker(@Value("${rag.chunking.max-tokens:500}") int maxTokens,
                   @Value("${rag.chunking.overlap-max-tokens:120}") int overlapMaxTokens) {
        this.maxTokens = maxTokens;
        this.hardMaxTokens = maxTokens * 3 / 2;
        this.overlapMaxTokens = overlapMaxTokens;
    }

    /** Rough estimate: ~4 characters per token for English text and code. Replaced by a real tokenizer later. */
    public static int estimateTokens(String text) {
        return (text.length() + 3) / 4;
    }

    public int maxTokens() {
        return maxTokens;
    }

    /** @return one list of blocks per chunk, in order */
    public List<List<String>> split(List<String> blocks) {
        List<List<String>> chunks = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentTokens = 0;

        for (String block : blocks) {
            int tokens = estimateTokens(block);
            boolean fits = currentTokens + tokens <= maxTokens;
            boolean glued = !current.isEmpty()
                    && belongsWithPrevious(current.get(current.size() - 1), block)
                    && currentTokens + tokens <= hardMaxTokens;

            if (!current.isEmpty() && !fits && !glued) {
                chunks.add(current);                                    // close the current chunk
                String previous = current.get(current.size() - 1);
                current = new ArrayList<>();
                currentTokens = 0;
                if (isOverlapCandidate(previous)) {                     // carry the last block over as context
                    current.add(previous);
                    currentTokens = estimateTokens(previous);
                }
            }
            current.add(block);
            currentTokens += tokens;
        }
        if (!current.isEmpty()) {
            chunks.add(current);
        }
        return chunks;
    }

    private boolean belongsWithPrevious(String previous, String block) {
        return ADMONITION.matcher(block).find()                          // a NOTE comments on what came before it
                || previous.stripTrailing().endsWith(":");              // "...as the following example shows:"
    }

    private boolean isOverlapCandidate(String block) {
        return !block.startsWith("```")                                 // never duplicate code
                && estimateTokens(block) <= overlapMaxTokens;           // only short prose is worth repeating
    }
}

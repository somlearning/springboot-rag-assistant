package com.springdocs.rag.ingestion;

import com.springdocs.rag.ingestion.chunker.*;
import com.springdocs.rag.store.ChunkIndexer;
import org.asciidoctor.ast.Section;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@ConditionalOnProperty(name = "rag.ingestion.enabled", havingValue = "true")
public class IngestionRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(IngestionRunner.class);

    // Markup that should NEVER survive cleaning. Finding any = a cleaner bug to fix.
    private static final Pattern LEFTOVER = Pattern.compile("javadoc:|xref:|configprop:|include-code::|\\{(url|code)-[a-z0-9-]+\\}");

    private final DocsCorpusLoader loader;
    private final AnchorTitleIndex anchorIndex;
    private final SectionTextExtractor extractor;
    private final ChunkFactory chunkFactory;
    private final ChunkWriter chunkWriter;
    private final Chunker chunker;
    private final ChunkIndexer chunkIndexer;

    public IngestionRunner(DocsCorpusLoader loader,
                           AnchorTitleIndex anchorIndex,
                           SectionTextExtractor extractor,
                           ChunkFactory chunkFactory,
                           ChunkWriter chunkWriter,
                           Chunker chunker,
                           ChunkIndexer chunkIndexer) {
        this.loader = loader;
        this.anchorIndex = anchorIndex;
        this.extractor = extractor;
        this.chunkFactory = chunkFactory;
        this.chunkWriter = chunkWriter;
        this.chunker = chunker;
        this.chunkIndexer = chunkIndexer;
    }

    @Override
    public void run(String... args) throws Exception {
        long start = System.currentTimeMillis();

        // PASS 1: parse every page once, then index anchor -> title across the whole corpus
        List<ParsedPage> pages = loader.loadAll();
        Map<String, String> titles = anchorIndex.build(pages);

        // PASS 2: clean every page intro and section, then chunk it
        List<Chunk> chunks = new ArrayList<>();
        int leftovers = 0;
        for (ParsedPage page : pages) {
            int before = chunks.size();
            List<String> intro = extractor.extractPreambleBlocks(page.document(), titles);
            if (!intro.isEmpty()) {
                chunks.addAll(chunkFactory.forPreamble(page, intro));
            }
            for (Section section : page.sections()) {
                List<String> blocks = extractor.extractBlocks(section, titles);
                if (blocks.isEmpty()) {
                    continue;                       // heading-only section: its content lives in its sub-sections
                }
                chunks.addAll(chunkFactory.forSection(page, section, blocks));
            }
            // A page with content but no chunks means text was silently lost
            if (chunks.size() == before && !page.document().getBlocks().isEmpty()) {
                log.warn("No chunks for page '{}' (id {})", page.document().getDoctitle(), page.document().getId());
            }
        }
        for (Chunk chunk : chunks) {
            if (hasLeftovers(chunk.id(), chunk.text())) leftovers++;
        }
        // id = anchor#index has no page path, so two pages with the same anchor would overwrite each other
        Set<String> ids = new HashSet<>();
        List<String> duplicates = chunks.stream().map(Chunk::id).filter(id -> !ids.add(id)).toList();
        if (!duplicates.isEmpty()) {
            log.warn("Duplicate chunk ids: {}", duplicates);
        }

        Path file = chunkWriter.write(chunks);
        report(chunks, leftovers, file, System.currentTimeMillis() - start);

        // Phase 2: embed what changed and store everything in Postgres
        if (leftovers > 0 || !duplicates.isEmpty()) {
            log.warn("Not storing: {} chunks with leftover markup, {} duplicate ids", leftovers, duplicates.size());
            return;
        }
        ChunkIndexer.IndexResult result = chunkIndexer.index(chunks);
        log.info("Indexing done: {} chunks | {} unchanged | {} embedded | {} deleted",
                result.total(), result.unchanged(), result.embedded(), result.deleted());
    }

    private void report(List<Chunk> chunks, int leftovers, Path file, long millis) {
        IntSummaryStatistics tokens = chunks.stream().mapToInt(Chunk::tokenCount).summaryStatistics();
        long splitSections = chunks.stream().filter(c -> c.chunkCount() > 1).map(Chunk::anchor).distinct().count();
        long overMax = chunks.stream().filter(c -> c.tokenCount() > chunker.maxTokens()).count();
        long tiny = chunks.stream().filter(c -> c.tokenCount() < 30).count();
        long placeholders = chunks.stream().filter(c -> c.text().contains("[Java example:")).count();

        log.info("Chunks: {} | tokens avg {} / min {} / max {} | total ~{}",
                tokens.getCount(), Math.round(tokens.getAverage()), tokens.getMin(), tokens.getMax(), tokens.getSum());
        log.info("Sections split: {} | chunks over {} tokens: {} | tiny chunks (<30 tokens): {}",
                splitSections, chunker.maxTokens(), overMax, tiny);
        log.info("Leftover markup: {} | missing code placeholders: {}", leftovers, placeholders);
        log.info("Wrote {} in {} ms", file, millis);
    }

    /** Logs a short excerpt around the first uncleaned macro, so it's easy to find and fix. */
    private boolean hasLeftovers(String id, String text) {
        Matcher m = LEFTOVER.matcher(text);
        if (!m.find()) {
            return false;
        }
        int from = Math.max(0, m.start() - 40);
        int to = Math.min(text.length(), m.end() + 60);
        log.warn("Uncleaned markup in {}: ...{}...", id, text.substring(from, to).replace('\n', ' '));
        return true;
    }
}

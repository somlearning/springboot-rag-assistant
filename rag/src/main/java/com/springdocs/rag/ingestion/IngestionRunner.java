package com.springdocs.rag.ingestion;

import org.asciidoctor.ast.Section;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class IngestionRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(IngestionRunner.class);

    // Markup that should NEVER survive cleaning. Finding any = a cleaner bug to fix.
    private static final Pattern LEFTOVER = Pattern.compile("javadoc:|xref:|include-code::|\\{(url|code)-[a-z0-9-]+\\}");

    private final DocsCorpusLoader loader;
    private final AnchorTitleIndex anchorIndex;
    private final SectionTextExtractor extractor;
    private final String testFile;

    public IngestionRunner(DocsCorpusLoader loader,
                           AnchorTitleIndex anchorIndex,
                           SectionTextExtractor extractor,
                           @Value("${rag.docs.test-file}") String testFile) {
        this.loader = loader;
        this.anchorIndex = anchorIndex;
        this.extractor = extractor;
        this.testFile = testFile;
    }

    @Override
    public void run(String... args) throws Exception {
        long start = System.currentTimeMillis();

        // PASS 1: parse every page once, then index anchor -> title across the whole corpus
        List<ParsedPage> pages = loader.loadAll();
        Map<String, String> titles = anchorIndex.build(pages);

        // PASS 2: extract clean text for every page intro and every section
        int sections = 0, intros = 0, leftovers = 0, placeholders = 0;
        long characters = 0;
        boolean samplePrinted = false;

        for (ParsedPage page : pages) {
            String intro = extractor.extractPreamble(page.document(), titles);
            if (!intro.isBlank()) {
                intros++;
                characters += intro.length();
                if (hasLeftovers(page.document().getId(), intro)) leftovers++;
            }

            for (Section section : page.sections()) {
                String text = extractor.extract(section, titles);
                sections++;
                characters += text.length();
                if (hasLeftovers(section.getId(), text)) leftovers++;
                if (text.contains("[Java example:")) placeholders++;

                // Print ONE sample (first section of the test file) so the console stays readable
                if (!samplePrinted && (page.module() + "/pages/" + page.pagePath()).equals(testFile)) {
                    System.out.println("\n===== SAMPLE: " + section.getId() + " | "
                            + TitleNormalizer.normalize(section.getTitle()) + "\n" + text + "\n=====\n");
                    samplePrinted = true;
                }
            }
        }

        log.info("Pages: {} | intros: {} | sections: {} | characters: {} (~{} tokens)",
                pages.size(), intros, sections, characters, characters / 4);
        log.info("Sections/intros with leftover markup: {} | sections with missing code placeholders: {}",
                leftovers, placeholders);
        log.info("Ingestion pass finished in {} ms", System.currentTimeMillis() - start);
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

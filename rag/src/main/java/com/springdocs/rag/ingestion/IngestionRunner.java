package com.springdocs.rag.ingestion;

import org.asciidoctor.ast.Section;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

@Component
public class IngestionRunner implements CommandLineRunner {

    private final AsciidocParser parser;
    private final SectionTextExtractor sectionTextExtractor;
    private final String sourcePath;
    private final String testFile;

    public IngestionRunner(AsciidocParser parser, SectionTextExtractor sectionTextExtractor, @Value("${rag.docs.source-path}")  String sourcePath, @Value("${rag.docs.test-file}") String testFile) {
        this.parser = parser;
        this.sectionTextExtractor = sectionTextExtractor;
        this.sourcePath = sourcePath;
        this.testFile = testFile;
    }

    /**
     * @param args
     * @throws Exception
     */
    @Override
    public void run(String... args) throws Exception {
        System.out.println(">>> IngestionRunner started, sourcePath=" + sourcePath);
        Path file = Path.of(sourcePath, testFile).toAbsolutePath().normalize();

        // Fail with a clear message instead of a cryptic stack trace
        if (!Files.exists(file)) {
            throw new IllegalStateException("Docs file not found: " + file
                    + " — check rag.docs.source-path or the DOCS_SOURCE_PATH env var");
        }

        for (Section s : parser.loadSections(file)) {
            System.out.println("\n===== " + s.getId() + " | " + s.getTitle());
            System.out.println(sectionTextExtractor.extract(s, Map.of()));
        }
    }

    }

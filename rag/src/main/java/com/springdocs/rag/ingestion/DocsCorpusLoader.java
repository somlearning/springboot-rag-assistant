package com.springdocs.rag.ingestion;

import org.asciidoctor.ast.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Finds every .adoc page in the configured modules and parses each one once. */
@Component
@ConditionalOnProperty(name = "rag.ingestion.enabled", havingValue = "true")
public class DocsCorpusLoader {

    private static final Logger log = LoggerFactory.getLogger(DocsCorpusLoader.class);

    private final AsciidocParser parser;
    private final Path sourceRoot;
    private final List<String> modules;

    public DocsCorpusLoader(AsciidocParser parser,
                            @Value("${rag.docs.source-path}") String sourcePath,
                            @Value("${rag.docs.modules}") String[] modules) {   // "reference,how-to" -> 2 elements
        this.parser = parser;
        this.sourceRoot = Path.of(sourcePath).toAbsolutePath().normalize();
        this.modules = List.of(modules);
    }

    public List<ParsedPage> loadAll() throws IOException {
        List<ParsedPage> pages = new ArrayList<>();
        for (String module : modules) {
            // Only the "pages" folder: each module also has a nav.adoc (the site menu), which is not content
            Path pagesDir = sourceRoot.resolve(module).resolve("pages");
            if (!Files.isDirectory(pagesDir)) {
                throw new IllegalStateException("Pages folder not found: " + pagesDir);
            }

            List<Path> files;
            try (Stream<Path> stream = Files.walk(pagesDir)) {          // try-with-resources: walk() holds open handles
                files = stream.filter(p -> p.toString().endsWith(".adoc"))
                        .sorted()                                 // stable order = reproducible runs
                        .toList();
            }

            for (Path file : files) {
                Document document = parser.load(file);
                String pagePath = pagesDir.relativize(file).toString().replace('\\', '/'); // Windows-safe
                pages.add(new ParsedPage(module, pagePath, document, parser.sections(document)));
            }
            log.info("Loaded {} pages from module '{}'", files.size(), module);
        }
        return pages;
    }
}


package com.springdocs.rag.ingestion;

import jakarta.annotation.PreDestroy;
import org.asciidoctor.Asciidoctor;
import org.asciidoctor.Options;
import org.asciidoctor.ast.Document;
import org.asciidoctor.ast.Section;
import org.asciidoctor.ast.StructuralNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Thin wrapper around AsciidoctorJ: parse a file into a tree, and list its sections. */
@Component
@ConditionalOnProperty(name = "rag.ingestion.enabled", havingValue = "true")
public class AsciidocParser {

    // Expensive to create (it boots a JRuby runtime), so create once and reuse
    private final Asciidoctor asciidoctor = Asciidoctor.Factory.create();

    /** Parse one .adoc file into a document tree (no HTML conversion). */
    public Document load(Path file) {
        return asciidoctor.loadFile(file.toFile(), Options.builder().build());
    }

    /** All sections of a document, at every level, flattened in reading order. */
    public List<Section> sections(Document document) {
        List<Section> result = new ArrayList<>();
        collectSections(document, result);
        return result;
    }

    private void collectSections(StructuralNode node, List<Section> out) {
        for (StructuralNode child : node.getBlocks()) {
            if (child instanceof Section s) {
                out.add(s);
                collectSections(s, out);
            }
        }
    }
    @PreDestroy
    public void close() {
        asciidoctor.close();                                // release the JRuby runtime on shutdown
    }
}
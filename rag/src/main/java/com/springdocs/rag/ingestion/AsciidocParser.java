package com.springdocs.rag.ingestion;

import jakarta.annotation.PreDestroy;
import org.asciidoctor.Asciidoctor;
import org.asciidoctor.Options;
import org.asciidoctor.ast.Document;
import org.asciidoctor.ast.Section;
import org.asciidoctor.ast.StructuralNode;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Component
public class AsciidocParser {

    // Expensive to create (it boots a JRuby runtime), so create once and reuse
    private final Asciidoctor asciidoctor = Asciidoctor.Factory.create();

    public void parse(Path file) {
        // load = parse into a tree; we are NOT converting to HTML
        Document document = asciidoctor.loadFile(file.toFile(), Options.builder().build());
        System.out.println("File: " + file.getFileName() + " | Title: " + document.getDoctitle());
        printNode(document, 0);
    }

    private void printNode(StructuralNode node, int depth) {
        String indent = "  ".repeat(depth);

        for (StructuralNode child : node.getBlocks()) {
            if (child instanceof Section section) {
                System.out.printf("%s[%d] %s | %s%n",
                        indent, section.getLevel(), section.getId(), section.getTitle());
                printNode(section, depth + 1);              // recurse: sections contain sections
            } else {
                String type = child.getContext();           // paragraph, listing, admonition, table...
                if ("admonition".equals(type)) {
                    type += ": " + child.getStyle();        // NOTE, TIP, WARNING...
                }
                System.out.printf("%s   - %s%n", indent, type);
            }
        }
    }
    //Add a method that returns every section as a flat list

    public List<Section> loadSections(Path file) {
        Document doc = asciidoctor.loadFile(file.toFile(), Options.builder().build());
        List<Section> result = new ArrayList<>();
        collectSections(doc, result);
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
package com.springdocs.rag.ingestion;

import org.asciidoctor.ast.Block;
import org.asciidoctor.ast.Cell;
import org.asciidoctor.ast.Document;
import org.asciidoctor.ast.ListItem;
import org.asciidoctor.ast.Row;
import org.asciidoctor.ast.Section;
import org.asciidoctor.ast.StructuralNode;
import org.asciidoctor.ast.Table;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Walks the blocks of ONE section and builds its clean text.
 * Sub-sections are skipped here: each section becomes its own unit of text.
 */
@Component
public class SectionTextExtractor {

    private static final Logger log = LoggerFactory.getLogger(SectionTextExtractor.class);

    private static final Pattern INCLUDE_CODE = Pattern.compile("^include-code::([\\w./-]+)\\[([^\\]]*)\\]$");

    private final TextCleaner cleaner;
    private final IncludeCodeResolver includeCode;

    public SectionTextExtractor(TextCleaner cleaner, IncludeCodeResolver includeCode) {
        this.cleaner = cleaner;
        this.includeCode = includeCode;
    }

    /**
     * Task 5: the clean text of one section as a LIST, one entry per top-level block.
     * The chunker needs block boundaries so it can split a long section between blocks,
     * never in the middle of a code block.
     * @param section      the section to extract
     * @param anchorTitles anchor -> title map for xref links
     */
    public List<String> extractBlocks(Section section, Map<String, String> anchorTitles) {
        List<String> parts = new ArrayList<>();
        for (StructuralNode block : section.getBlocks()) {
            if (block instanceof Section) {
                continue;
            }
            String text = blockText(block, section.getId(), anchorTitles);
            if (text != null && !text.isBlank()) {
                parts.add(text.strip());
            }
        }
        return parts;
    }

    /** The whole section as one string (blocks separated by a blank line). */
    public String extract(Section section, Map<String, String> anchorTitles) {
        return String.join("\n\n", extractBlocks(section, anchorTitles));
    }

    /**
     * Task 4b: the page intro text. Text before the first == heading is not inside any Section;
     * AsciidoctorJ puts it in a "preamble" block that is the document's first child.
     * The document id (e.g. "howto.data-access") plays the role of the section id,
     * which is also what the include-code path rule needs for code in the intro.
     */
    public List<String> extractPreambleBlocks(Document document, Map<String, String> anchorTitles) {
        if (document.getBlocks().isEmpty()) {
            return List.of();
        }
        StructuralNode first = document.getBlocks().get(0);
        if (!"preamble".equals(first.getContext())) {
            // AsciidoctorJ only creates a preamble when the page has == headings. Without any,
            // the text hangs directly off the document, so take all of it.
            boolean hasSections = document.getBlocks().stream().anyMatch(b -> b instanceof Section);
            return hasSections ? List.of() : childrenBlocks(document, document.getId(), anchorTitles);
        }
        return childrenBlocks(first, document.getId(), anchorTitles);
    }

    /** The page intro as one string. */
    public String extractPreamble(Document document, Map<String, String> anchorTitles) {
        return String.join("\n\n", extractPreambleBlocks(document, anchorTitles));
    }

    /** Converts ONE block into clean text, based on what kind of block it is. */
    private String blockText(StructuralNode block, String sectionId, Map<String, String> titles) {
        switch (block.getContext()) {

            case "listing", "literal" -> {
                String language = "configprops".equals(block.getStyle())
                        ? "yaml"
                        : String.valueOf(block.getAttribute("language", ""));
                return codeFence(source(block), language);
            }

            case "paragraph" -> {
                return paragraphText(source(block), sectionId, titles);
            }

            case "admonition" -> {
                String body = block.getBlocks().isEmpty()
                        ? cleaner.clean(source(block), titles)
                        : children(block, sectionId, titles);
                return block.getStyle() + ": " + body;
            }

            case "ulist", "olist" -> {
                StringBuilder sb = new StringBuilder();
                for (StructuralNode node : ((org.asciidoctor.ast.List) block).getItems()) {
                    ListItem item = (ListItem) node;
                    sb.append("- ")
                            .append(cleaner.clean(item.getSource(), titles))
                            .append('\n');
                    if (!item.getBlocks().isEmpty()) {
                        String nested = children(item, sectionId, titles);
                        sb.append(nested.indent(2));
                    }
                }
                return sb.toString();
            }

            case "table" -> {
                return tableText((Table) block, titles);
            }

            default -> {
                if (!block.getBlocks().isEmpty()) {
                    return children(block, sectionId, titles);
                }
                String source = source(block);
                if (source == null) {
                    log.debug("Skipping unhandled block type '{}' in section {}", block.getContext(), sectionId);
                    return null;
                }
                return cleaner.clean(source, titles);
            }
        }
    }

    /** Processes all child blocks of a container block; one list entry per child. */
    private List<String> childrenBlocks(StructuralNode parent, String sectionId, Map<String, String> titles) {
        List<String> parts = new ArrayList<>();
        for (StructuralNode child : parent.getBlocks()) {
            String text = blockText(child, sectionId, titles);
            if (text != null && !text.isBlank()) {
                parts.add(text.strip());
            }
        }
        return parts;
    }

    /** Processes all child blocks of a container block and joins their text. */
    private String children(StructuralNode parent, String sectionId, Map<String, String> titles) {
        return String.join("\n\n", childrenBlocks(parent, sectionId, titles));
    }

    /** Flattens a table into simple "| cell | cell |" lines an LLM can read. */
    private String tableText(Table table, Map<String, String> titles) {
        List<Row> rows = new ArrayList<>(table.getHeader());
        rows.addAll(table.getBody());
        StringBuilder sb = new StringBuilder();
        for (Row row : rows) {
            List<String> cells = new ArrayList<>();
            for (Cell cell : row.getCells()) {
                cells.add(cleaner.clean(cell.getSource(), titles));
            }
            sb.append("| ")
                    .append(String.join(" | ", cells))
                    .append(" |\n");
        }
        return sb.toString();
    }

    /**
     * A paragraph can mix normal text lines and include-code lines when the author didn't put a
     * blank line between them. Walk it line by line: text lines are collected and cleaned together,
     * each include-code line becomes its own code block, in the original order.
     */
    private String paragraphText(String source, String sectionId, Map<String, String> titles) {
        List<String> parts = new ArrayList<>();
        StringBuilder prose = new StringBuilder();
        for (String line : source.split("\n")) {
            Matcher m = INCLUDE_CODE.matcher(line.strip());
            if (m.matches()) {
                flushProse(prose, parts, titles);
                parts.add(includeCode.resolve(sectionId, m.group(1), m.group(2)));
            } else {
                prose.append(line).append('\n');
            }
        }
        flushProse(prose, parts, titles);
        return String.join("\n\n", parts);
    }

    /** Cleans the collected text lines (if any), adds them to parts, and resets the buffer. */
    private void flushProse(StringBuilder prose, List<String> parts, Map<String, String> titles) {
        if (prose.isEmpty()) {
            return;
        }
        String text = cleaner.clean(prose.toString(), titles);
        if (!text.isBlank()) {
            parts.add(text);
        }
        prose.setLength(0);
    }

    /**
     * getSource() is NOT on StructuralNode: in AsciidoctorJ 3.x it lives on Block
     * (and separately on ListItem and Cell). Sections, lists and tables are not Blocks.
     * This helper returns the raw text if the node is a Block, otherwise null.
     */
    private String source(StructuralNode node) {
        return (node instanceof Block b)
                ? b.getSource()
                : null;
    }

    /** Wraps code in Markdown-style ``` fences so the LLM can tell code from prose. */
    private String codeFence(String code, String language) {
        if (code == null) {
            return null;
        }
        return "```" + language + "\n"
                + code.strip() + "\n"
                + "```";
    }
}

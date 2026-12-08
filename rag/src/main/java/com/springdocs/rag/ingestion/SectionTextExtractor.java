package com.springdocs.rag.ingestion;              // Same package as the other ingestion classes (change to yours)

import org.asciidoctor.ast.*;
import org.slf4j.Logger;                                      // Logging API (SLF4J), comes with Spring Boot
import org.slf4j.LoggerFactory;                               // Creates Logger instances
import org.springframework.stereotype.Component;              // Marks this class as a Spring-managed bean

import java.util.ArrayList;                                   // Growable list implementation
import java.util.List;                                        // java.util.List (NOT the AsciiDoc List, see the ulist case below)
import java.util.Map;                                         // For the anchor -> title lookup map
import java.util.regex.Matcher;                               // Result of applying a regex to a string
import java.util.regex.Pattern;                               // A compiled regex

/**
 * Walks the blocks of ONE section and builds its clean text.
 * Sub-sections are skipped here: each section becomes its own unit of text.
 */
@Component                                                    // Spring creates one instance and can inject it into IngestionRunner
public class SectionTextExtractor {

    // Logger for this class; messages show the class name in the console
    private static final Logger log = LoggerFactory.getLogger(SectionTextExtractor.class);

    // Regex for a whole paragraph that is ONLY an include-code line, e.g. "include-code::custom/MyDataSourceConfiguration[]"
    //   ^                 start of the text
    //   include-code::    the literal macro name
    //   ([\w/]+)          GROUP 1: the target path, letters/digits/underscore/slash ("custom/MyDataSourceConfiguration")
    //   \[[^\]]*\]        the square brackets and anything inside them ("[]")
    //   $                 end of the text, so the paragraph must contain nothing else
    // AsciidoctorJ doesn't know Spring's custom include-code macro, so these lines arrive as plain paragraphs.
    private static final Pattern INCLUDE_CODE = Pattern.compile("^include-code::([\\w/]+)\\[[^\\]]*\\]$");

    private final TextCleaner cleaner;                        // Cleans inline macros (javadoc:, xref:, {url-...})
    private final IncludeCodeResolver includeCode;            // Finds the real Java file behind include-code::

    // Constructor injection: Spring passes in the two beans this class depends on
    public SectionTextExtractor(TextCleaner cleaner, IncludeCodeResolver includeCode) {
        this.cleaner = cleaner;                               // Keep a reference to the cleaner
        this.includeCode = includeCode;                       // Keep a reference to the resolver
    }

    /**
     * Entry point: returns the clean text of one section.
     * @param section      the section to extract
     * @param anchorTitles anchor -> title map for xref links (Map.of() until pass 1 exists)
     */
    public String extract(Section section, Map<String, String> anchorTitles) {
        List<String> parts = new ArrayList<>();               // Collects the clean text of each block, in order
        for (StructuralNode block : section.getBlocks()) {    // Loop over the section's direct children
            if (block instanceof Section) {                   // A child section (sub-heading)...
                continue;                                     // ...is skipped: it is extracted separately as its own section
            }
            String text = blockText(block, section.getId(), anchorTitles); // Turn this one block into clean text
            if (text != null && !text.isBlank()) {            // Ignore blocks that produced nothing
                parts.add(text.strip());                      // Remove leading/trailing whitespace and keep it
            }
        }
        return String.join("\n\n", parts);                    // Blank line between blocks, like paragraphs in a document
    }
    private String source(StructuralNode node) {
        return (node instanceof Block b) ? b.getSource() : null;
    }

    /** Converts ONE block into clean text, based on what kind of block it is. */
    private String blockText(StructuralNode block, String sectionId, Map<String, String> titles) {
        switch (block.getContext()) {                         // getContext() = block type: "paragraph", "listing", "admonition"...

            case "listing", "literal" -> {                    // Code or config blocks (between ---- lines) and literal text
                String language = "configprops".equals(block.getStyle())   // Spring's [configprops,yaml] blocks...
                        ? "yaml"                                           // ...are YAML config examples
                        : String.valueOf(block.getAttribute("language", "")); // Otherwise read [source,java] etc., or "" if absent
                return codeFence(source(block), language); // Keep the code exactly as written, wrapped in ``` fences
            }

            case "paragraph" -> {                             // Normal text paragraph
                String source = source(block).strip();    // getSource() = the RAW text, macros included
                Matcher m = INCLUDE_CODE.matcher(source);     // Check whether this paragraph is an include-code line
                if (m.matches()) {                            // matches() = the WHOLE paragraph fits the pattern
                    String code = includeCode.resolve(sectionId, m.group(1)); // Load the real Java file (or a placeholder)
                    return codeFence(code, "java");           // Wrap it as a Java code block
                }
                return cleaner.clean(source, titles);         // Ordinary paragraph: just clean the inline macros
            }

            case "admonition" -> {                            // NOTE / TIP / IMPORTANT / WARNING / CAUTION
                String body = block.getBlocks().isEmpty()     // One-line form "NOTE: text" has no child blocks...
                        ? cleaner.clean(source(block), titles)   // ...so clean its own text
                        : children(block, sectionId, titles);        // Block form [NOTE]==== ... ==== has children: process them
                return block.getStyle() + ": " + body;        // Put the label back, e.g. "TIP: Spring Boot will expose..."
            }

            case "ulist", "olist" -> {                        // Bulleted (unordered) or numbered (ordered) list
                StringBuilder sb = new StringBuilder();       // Efficient way to build up a multi-line string
                // Fully qualified name because java.util.List is already imported
                for (StructuralNode item : ((org.asciidoctor.ast.List) block).getItems()) { // Each list item
                    sb.append("- ")                           // Write every item as a simple "- " bullet
                      .append(cleaner.clean(((ListItem) item).getSource(), titles)) // The item's cleaned text
                      .append('\n');                          // One item per line
                }
                return sb.toString();                         // The whole list as text
            }

            case "table" -> {                                 // A table
                return tableText((Table) block, titles);      // Flatten it into "| a | b |" lines (helper below)
            }

            default -> {                                      // Anything else: example, sidebar, open, quote blocks...
                if (!block.getBlocks().isEmpty()) {           // A container block that holds other blocks...
                    return children(block, sectionId, titles); // ...so process its children instead
                }
                String source = source(block);            // Otherwise try its raw text
                if (source == null) {                         // Some block types have no text (e.g. images, breaks)
                    log.debug("Skipping unhandled block type '{}' in section {}", block.getContext(), sectionId); // Note it quietly
                    return null;                              // Nothing to add
                }
                return cleaner.clean(source, titles);         // Clean whatever text it has
            }
        }
    }

    /** Processes all child blocks of a container block and joins their text. */
    private String children(StructuralNode parent, String sectionId, Map<String, String> titles) {
        List<String> parts = new ArrayList<>();               // Collects each child's text
        for (StructuralNode child : parent.getBlocks()) {     // Loop over the children
            String text = blockText(child, sectionId, titles); // Recursion: a child is handled exactly like any block
            if (text != null && !text.isBlank()) {            // Skip empty results
                parts.add(text.strip());                      // Keep trimmed text
            }
        }
        return String.join("\n\n", parts);                    // Blank line between children
    }

    /** Flattens a table into simple "| cell | cell |" lines an LLM can read. */
    private String tableText(Table table, Map<String, String> titles) {
        List<Row> rows = new ArrayList<>(table.getHeader());  // Start with the header row(s)
        rows.addAll(table.getBody());                         // Then add the body rows
        StringBuilder sb = new StringBuilder();               // Builds the output text
        for (Row row : rows) {                                // Each row...
            List<String> cells = new ArrayList<>();           // ...collects its cells' text
            for (Cell cell : row.getCells()) {                // Each cell in the row
                cells.add(cleaner.clean(cell.getSource(), titles)); // Cell text, with macros cleaned
            }
            sb.append("| ")                                   // Row start
              .append(String.join(" | ", cells))              // Cells separated by " | "
              .append(" |\n");                                // Row end and newline
        }
        return sb.toString();                                 // The whole table as text
    }

    /** Wraps code in Markdown-style ``` fences so the LLM can tell code from prose. */
    private String codeFence(String code, String language) {
        return "```" + language + "\n"                        // Opening fence with the language, e.g. ```java
                + code.strip() + "\n"                         // The code itself, trimmed
                + "```";                                      // Closing fence
    }
}

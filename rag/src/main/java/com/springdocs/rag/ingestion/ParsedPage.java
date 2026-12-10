package com.springdocs.rag.ingestion;

import org.asciidoctor.ast.Document;
import org.asciidoctor.ast.Section;

import java.util.List;

/**
 * One parsed docs page, kept in memory between pass 1 and pass 2 so each file is parsed only once.
 *
 * @param module   "reference" or "how-to"
 * @param pagePath path inside the module's pages folder, e.g. "data/sql.adoc" (always forward slashes)
 * @param document the AsciidoctorJ tree
 * @param sections every section of the page, flattened in reading order
 */
public record ParsedPage(String module, String pagePath, Document document, List<Section> sections) {
}

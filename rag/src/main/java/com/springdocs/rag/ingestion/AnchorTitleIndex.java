package com.springdocs.rag.ingestion;

import org.asciidoctor.ast.Document;
import org.asciidoctor.ast.Section;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PASS 1: anchor -> title for every page and section in the corpus.
 * Needed because "xref:...#some.anchor[]" has empty brackets: the link text is the
 * target's title, which only exists in the OTHER file.
 */
@Component
public class AnchorTitleIndex {

    private static final Logger log = LoggerFactory.getLogger(AnchorTitleIndex.class);

    public Map<String, String> build(List<ParsedPage> pages) {
        Map<String, String> titles = new HashMap<>();
        for (ParsedPage page : pages) {
            Document document = page.document();
            String pageTitle = TitleNormalizer.normalize(document.getDoctitle());
            if (document.getId() != null) {                                    // page-level anchor, e.g. howto.data-access
                titles.put(document.getId(), pageTitle);
            }
            // Whole-page links have no anchor: xref:reference:features/profiles.adoc[]
            titles.put(page.module() + ":" + page.pagePath(), pageTitle);
            for (Section section : page.sections()) {
                if (section.getId() == null) {
                    continue;
                }
                String previous = titles.put(section.getId(), TitleNormalizer.normalize(section.getTitle()));
                if (previous != null) {
                    log.warn("Duplicate anchor '{}' in {}/{}", section.getId(), page.module(), page.pagePath());
                }
            }
        }
        log.info("Anchor index built: {} anchors", titles.size());
        return Map.copyOf(titles);                                             // immutable from here on
    }
}

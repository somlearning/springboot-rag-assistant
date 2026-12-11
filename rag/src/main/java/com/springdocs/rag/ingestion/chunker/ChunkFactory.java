package com.springdocs.rag.ingestion.chunker;

import com.springdocs.rag.ingestion.ParsedPage;
import com.springdocs.rag.ingestion.TitleNormalizer;
import org.asciidoctor.ast.ContentNode;
import org.asciidoctor.ast.Section;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** Turns a section's (or page intro's) blocks into Chunk records with all their metadata. */
@Component
public class ChunkFactory {

    private final Chunker chunker;
    private final String version;
    private final String productLabel;
    private final String baseUrl;

    public ChunkFactory(Chunker chunker,
                        @Value("${rag.docs.version}") String version,
                        @Value("${rag.docs.base-url}") String baseUrl) {
        this.chunker = chunker;
        this.version = version;
        // "4.1.3" -> "Spring Boot 4.1": minor version is enough for a human-readable breadcrumb
        String[] parts = version.split("\\.");
        this.productLabel = "Spring Boot " + parts[0] + (parts.length > 1 ? "." + parts[1] : "");
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }

    /** Chunks for the page intro (text before the first heading). */
    public List<Chunk> forPreamble(ParsedPage page, List<String> blocks) {
        String pageTitle = pageTitle(page);
        String anchor = page.document().getId() != null
                ? page.document().getId()
                : page.module() + ":" + page.pagePath();
        String breadcrumb = productLabel + " > " + moduleLabel(page.module()) + " > " + pageTitle;
        return build(page, anchor, pageTitle, breadcrumb, url(page, null), blocks);
    }

    /** Chunks for one section. */
    public List<Chunk> forSection(ParsedPage page, Section section, List<String> blocks) {
        String breadcrumb = productLabel + " > " + moduleLabel(page.module()) + " > " + pageTitle(page)
                + " > " + String.join(" > ", sectionPath(section));
        return build(page, section.getId(), TitleNormalizer.normalize(section.getTitle()),
                breadcrumb, url(page, section.getId()), blocks);
    }

    private List<Chunk> build(ParsedPage page, String anchor, String sectionTitle,
                              String breadcrumb, String url, List<String> blocks) {
        List<List<String>> groups = chunker.split(blocks);
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < groups.size(); i++) {
            String text = String.join("\n\n", groups.get(i));
            chunks.add(new Chunk(
                    anchor + "#" + i,
                    version,
                    page.module(),
                    page.module() + "/pages/" + page.pagePath(),
                    pageTitle(page),
                    sectionTitle,
                    breadcrumb,
                    anchor,
                    url,
                    i,
                    groups.size(),
                    Chunker.estimateTokens(text),
                    text));
        }
        return chunks;
    }

    /** Titles from the top-level section down to this one: walk up getParent() until we leave the sections. */
    private List<String> sectionPath(Section section) {
        List<String> titles = new ArrayList<>();
        ContentNode node = section;
        while (node instanceof Section s) {
            titles.add(0, TitleNormalizer.normalize(s.getTitle()));    // insert at the front: we're walking upwards
            node = s.getParent();
        }
        return titles;
    }

    private String pageTitle(ParsedPage page) {
        return TitleNormalizer.normalize(page.document().getDoctitle());
    }

    private String moduleLabel(String module) {
        return switch (module) {
            case "reference" -> "Reference";
            case "how-to" -> "How-to";
            default -> module;
        };
    }

    /** "how-to" + "data-access.adoc" + anchor -> https://docs.spring.io/spring-boot/how-to/data-access.html#anchor */
    private String url(ParsedPage page, String anchor) {
        String pageUrl = baseUrl + page.module() + "/" + page.pagePath().replaceFirst("\\.adoc$", ".html");
        return anchor == null ? pageUrl : pageUrl + "#" + anchor;
    }
}

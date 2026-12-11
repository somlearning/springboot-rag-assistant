package com.springdocs.rag.ingestion.chunker;

/**
 * One unit of retrieval: what gets embedded in Phase 2 and returned as a citation.
 *
 * @param id           stable, unique id: "<anchor>#<chunkIndex>"
 * @param version      Spring Boot docs version, e.g. "4.1.3" (enables version filtering later)
 * @param module       "reference" or "how-to"
 * @param sourcePath   file inside the docs, e.g. "how-to/pages/data-access.adoc"
 * @param pageTitle    title of the page, e.g. "Data Access"
 * @param sectionTitle title of the section, or the page title for a page intro
 * @param breadcrumb   e.g. "Spring Boot 4.1 > How-to > Data Access > Configure a Custom DataSource"
 * @param anchor       section anchor for deep links (the page id for a page intro)
 * @param url          public docs URL including #anchor: the clickable citation
 * @param chunkIndex   0-based position when a section was split
 * @param chunkCount   how many chunks the section was split into (1 = not split)
 * @param tokenCount   estimated tokens of the text (characters / 4)
 * @param text         the clean chunk text
 */
public record Chunk(String id,
                    String version,
                    String module,
                    String sourcePath,
                    String pageTitle,
                    String sectionTitle,
                    String breadcrumb,
                    String anchor,
                    String url,
                    int chunkIndex,
                    int chunkCount,
                    int tokenCount,
                    String text) {

    /**
     * What gets sent to the embedding model in Phase 2: the breadcrumb gives a context-free
     * fragment ("set this property to true") the context it needs to be found.
     * Not a record component, so it is not written to chunks.jsonl.
     */
    public String embeddingText() {
        return breadcrumb + "\n\n" + text;
    }
}

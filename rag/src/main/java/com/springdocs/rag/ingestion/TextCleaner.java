package com.springdocs.rag.ingestion;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns raw AsciiDoc inline markup into plain text an LLM can read.
 * Pure string logic, no AsciidoctorJ, so it is easy to unit test.
 */
@Component
public class TextCleaner {

    // javadoc:javax.sql.DataSource[]   javadoc:org...Bean[format=annotation]
    private static final Pattern JAVADOC = Pattern.compile("javadoc:([^\\[\\s]+)\\[([^\\]]*)\\]");

    // xref:reference:data/sql.adoc#data.sql.datasource[]   xref:...[Some text]
    private static final Pattern XREF = Pattern.compile("xref:([^\\[\\s]+)\\[([^\\]]*)\\]");

    // {url-spring-data-site}[Spring Data project page]
    // {code-spring-boot-jdbc-src}/autoconfigure/X.java[`X`]   (optionally prefixed with link:)
    private static final Pattern ATTRIBUTE_LINK = Pattern.compile("(?:link:)?\\{[a-z0-9-]+\\}[^\\[\\s]*\\[([^\\]]*)\\]");

    // https://example.com[Link text]
    private static final Pattern URL_LINK = Pattern.compile("(?:link:)?https?://[^\\[\\s]+\\[([^\\]]*)\\]");

    /**
     * @param raw          raw AsciiDoc text of one block
     * @param anchorTitles anchor -> section title map (built in pass 1; pass Map.of() for now)
     */
    public String clean(String raw, Map<String, String> anchorTitles) {
        if (raw == null) {
            return "";
        }
        String text = raw;
        // ORDER MATTERS: javadoc first. An xref label can contain a javadoc macro, e.g.
        // xref:...[configuring a single custom javadoc:javax.sql.DataSource[]]
        // and its inner "[]" would cut the xref match short if we did xref first.
        text = replaceJavadoc(text);
        text = replaceXref(text, anchorTitles);
        text = ATTRIBUTE_LINK.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1)));
        text = URL_LINK.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1)));
        return text.strip();
    }

    private String replaceJavadoc(String text) {
        return JAVADOC.matcher(text).replaceAll(m -> {
            String target = m.group(1);
            String attrs = m.group(2);

            int hash = target.indexOf('#');
            String name = (hash >= 0)
                    ? target.substring(hash + 1)                          // method ref: ...Builder#type(Class) -> type(Class)
                    : target.substring(target.lastIndexOf('.') + 1);      // class ref: javax.sql.DataSource -> DataSource

            if (!attrs.isBlank() && !attrs.startsWith("format=")) {
                name = attrs;                                             // explicit link text wins
            } else if (attrs.contains("format=annotation")) {
                name = "@" + name;                                        // Bean -> @Bean
            }
            return Matcher.quoteReplacement(name);
        });
    }

    private String replaceXref(String text, Map<String, String> anchorTitles) {
        return XREF.matcher(text).replaceAll(m -> {
            String target = m.group(1);
            String label = m.group(2);
            if (!label.isBlank()) {
                return Matcher.quoteReplacement(label);
            }
            String anchor = target.contains("#") ? target.substring(target.indexOf('#') + 1) : target;
            String title = anchorTitles.getOrDefault(anchor, humanize(anchor));
            return Matcher.quoteReplacement("\"" + title + "\"");
        });
    }

    /** Fallback until pass 1 exists: "data.sql.datasource.connection-pool" -> "connection pool" */
    private String humanize(String anchor) {
        return anchor.substring(anchor.lastIndexOf('.') + 1).replace('-', ' ');
    }
}

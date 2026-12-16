package com.springdocs.rag.ingestion;

import org.springframework.stereotype.Component;

import java.util.Locale;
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

    // configprop:server.port[]   configprop:server.port[format=envvar]
    private static final Pattern CONFIGPROP = Pattern.compile("configprop:([^\\[\\s]+)\\[([^\\]]*)\\]");

    // xref:reference:data/sql.adoc#data.sql.datasource[]   xref:...[Some text]
    private static final Pattern XREF = Pattern.compile("xref:([^\\[\\s]+)\\[([^\\]]*)\\]");

    // {url-spring-data-site}[Spring Data project page]
    private static final Pattern BARE_URL_ATTRIBUTE = Pattern.compile("\\{url-([a-z0-9-]+)\\}");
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
        text = replaceConfigprop(text);                 // also before xref: same nested "[]" problem
        text = replaceXref(text, anchorTitles);
        text = ATTRIBUTE_LINK.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1)));
        text = BARE_URL_ATTRIBUTE.matcher(text).replaceAll(m -> m.group(1).replace('-', ' '));   // NEW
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

    /** configprop:a.b-c[] -> a.b-c ; with format=envvar -> A_BC, as the rendered docs show it. */
    private String replaceConfigprop(String text) {
        return CONFIGPROP.matcher(text).replaceAll(m -> {
            String name = m.group(1);
            if (m.group(2).contains("format=envvar")) {
                name = name.replace("-", "").replace('.', '_').toUpperCase(Locale.ROOT);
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
            // With "#": look up the section anchor. Without: it's a whole-page link like
            // "reference:features/profiles.adoc", which the index also stores (module:pagePath -> page title)
            String anchor = target.contains("#") ? target.substring(target.indexOf('#') + 1) : target;
            String title = anchorTitles.get(anchor);
            if (title == null) {
                title = humanize(anchor);                                    // target outside our corpus (appendix, plugins...)
            }
            return Matcher.quoteReplacement("\"" + title + "\"");
        });
    }

    /**
     * Fallback when the target isn't in the index:
     *   "data.sql.datasource.connection-pool"       -> "connection pool"
     *   "reference:features/profiles.adoc"          -> "profiles"
     *   "reference:packaging/container-images/index.adoc" -> "container images"
     */
    private String humanize(String key) {
        String name = key.replaceFirst("^[a-z-]+:", "")                 // drop a module prefix like "reference:"
                         .replaceFirst("\\.adoc$", "");                 // drop the file extension
        if (name.endsWith("/index")) {
            name = name.substring(0, name.length() - "/index".length()); // ".../container-images/index" -> folder name
        }
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('.')) + 1);
        return name.replace('-', ' ');
    }
}

package com.springdocs.rag.ingestion;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * getTitle() returns a CONVERTED title: "Spring Data's" comes back as "Spring Data&#8217;s",
 * and `code` comes back wrapped in <code> tags. This turns it back into plain text.
 */
public final class TitleNormalizer {

    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");                     // <code>, </code>, <em>...
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x?)([0-9a-fA-F]+);"); // &#8217;  or  &#x2019;

    private TitleNormalizer() {                     // static helpers only: no instances
    }

    public static String normalize(String title) {
        if (title == null) {
            return "";
        }
        String text = HTML_TAG.matcher(title).replaceAll("");
        text = NUMERIC_ENTITY.matcher(text).replaceAll(m -> {
            int radix = m.group(1).isEmpty() ? 10 : 16;               // "x" prefix means hexadecimal
            int codePoint = Integer.parseInt(m.group(2), radix);
            return Matcher.quoteReplacement(new String(Character.toChars(codePoint)));
        });
        return text.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")                             // &amp; LAST, or "&amp;lt;" would decode twice
                .strip();
    }
}

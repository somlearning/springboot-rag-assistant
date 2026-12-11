package com.springdocs.rag.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves "include-code::custom/MyDataSourceConfiguration[]" to the real example source file,
 * and returns it as a fenced code block ready to put in the text.
 *
 * Path rule: section anchor "howto.data-access.configure-custom-datasource"
 *   -> remove dashes, dots to slashes -> "howto/dataaccess/configurecustomdatasource"
 *   -> + "/custom/MyDataSourceConfiguration.java" under org/springframework/boot/docs
 *
 * Also handles:
 *   - "../MyEndpoint"  : the example lives in the PARENT section's package (normalize() resolves "..")
 *   - "[tag=write]"    : include only the lines between "// tag::write[]" and "// end::write[]"
 *   - "[tag=*]"        : include every tagged region
 *   - Kotlin-only examples: fall back to the .kt file when there is no .java file
 */
@Component
public class IncludeCodeResolver {

    private static final Logger log = LoggerFactory.getLogger(IncludeCodeResolver.class);

    // "// tag::write[]" and "// end::write[]" markers inside the example files
    private static final Pattern TAG_START = Pattern.compile("//\\s*tag::([\\w*-]+)\\[\\]");
    private static final Pattern TAG_END = Pattern.compile("//\\s*end::([\\w*-]+)\\[\\]");
    // "tag=write" inside the macro's brackets
    private static final Pattern TAG_ATTRIBUTE = Pattern.compile("tag=([\\w*-]+)");

    private final Path javaRoot;
    private final Path kotlinRoot;

    public IncludeCodeResolver(@Value("${rag.docs.code-path}") String codePath) {
        Path javaSources = Path.of(codePath).toAbsolutePath().normalize();          // .../src/main/java
        this.javaRoot = javaSources.resolve("org/springframework/boot/docs");
        this.kotlinRoot = javaSources.resolveSibling("kotlin")                       // .../src/main/kotlin
                .resolve("org/springframework/boot/docs");
    }

    /**
     * @param sectionId  anchor of the section containing the macro
     * @param target     macro target, e.g. "custom/MyDataSourceConfiguration" or "../MyEndpoint"
     * @param attributes text inside the brackets, e.g. "" or "tag=write"
     * @return a fenced code block, or a placeholder if the file can't be found
     */
    public String resolve(String sectionId, String target, String attributes) {
        String packagePath = sectionId.replace("-", "").replace('.', '/');

        Path javaFile = javaRoot.resolve(packagePath).resolve(target + ".java").normalize();
        Path kotlinFile = kotlinRoot.resolve(packagePath).resolve(target + ".kt").normalize();

        Path file;
        String language;
        if (Files.exists(javaFile)) {
            file = javaFile;
            language = "java";
        } else if (Files.exists(kotlinFile)) {
            file = kotlinFile;                                      // a few examples exist only in Kotlin
            language = "kotlin";
        } else {
            // Never crash a 117-file batch over one missing example: warn and continue
            log.warn("include-code not found: {} (section {})", javaFile, sectionId);
            return placeholder(target);
        }

        try {
            String code = stripLicenseHeader(Files.readString(file));
            Matcher tag = TAG_ATTRIBUTE.matcher(attributes == null ? "" : attributes);
            if (tag.find()) {
                String region = selectTagged(code, tag.group(1));
                if (region == null) {
                    log.warn("Tag '{}' not found in {}, using the whole file", tag.group(1), file);
                } else {
                    code = region;
                }
            }
            code = removeTagMarkers(code);
            return "```" + language + "\n" + tidy(code) + "\n```";
        } catch (IOException e) {
            log.warn("Could not read {}: {}", file, e.getMessage());
            return placeholder(target);
        }
    }

    /** Lines inside the matching "// tag::name[] ... // end::name[]" regions; "*" matches every tag. Null if none. */
    private String selectTagged(String code, String wanted) {
        StringBuilder out = new StringBuilder();
        int depth = 0;                                              // > 0 while inside a matching region
        boolean found = false;
        for (String line : code.split("\n", -1)) {
            Matcher start = TAG_START.matcher(line);
            if (start.find()) {
                if (wanted.equals("*") || wanted.equals(start.group(1))) {
                    depth++;
                    found = true;
                }
                continue;                                           // never output the marker itself
            }
            Matcher end = TAG_END.matcher(line);
            if (end.find()) {
                if (wanted.equals("*") || wanted.equals(end.group(1))) {
                    depth = Math.max(0, depth - 1);
                }
                continue;
            }
            if (depth > 0) {
                out.append(line).append('\n');
            }
        }
        return found ? out.toString() : null;
    }

    /** Tag marker comments are build instructions, not code: drop those lines. */
    private String removeTagMarkers(String code) {
        StringBuilder out = new StringBuilder();
        for (String line : code.split("\n", -1)) {
            if (!TAG_START.matcher(line).find() && !TAG_END.matcher(line).find()) {
                out.append(line).append('\n');
            }
        }
        return out.toString();
    }

    /**
     * Drop blank lines at the start and end, then remove the indentation shared by all lines.
     * A tagged region taken from inside a class is indented one level; without this, the first
     * line would lose its indent (strip) while the rest keep theirs.
     */
    private String tidy(String code) {
        return code.replaceFirst("^(?:[ \\t]*\\R)+", "")      // leading blank lines only, keep the first line's indent
                .stripTrailing()                             // trailing blank lines (also stops stripIndent counting them)
                .stripIndent();                              // remove the common indentation (Java 15+)
    }

    private String placeholder(String target) {
        return "[Java example: " + target.substring(target.lastIndexOf('/') + 1) + "]";
    }

    /** Every example starts with a ~15-line Apache license comment: pure token waste for RAG. */
    private String stripLicenseHeader(String code) {
        String trimmed = code.stripLeading();
        if (trimmed.startsWith("/*")) {
            int end = trimmed.indexOf("*/");
            if (end >= 0) {
                return trimmed.substring(end + 2).stripLeading();
            }
        }
        return trimmed;
    }
}

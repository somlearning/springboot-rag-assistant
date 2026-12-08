package com.springdocs.rag.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Resolves "include-code::custom/MyDataSourceConfiguration[]" to the real Java source file.
 *
 * Rule: section anchor "howto.data-access.configure-custom-datasource"
 *   -> remove dashes, dots to slashes -> "howto/dataaccess/configurecustomdatasource"
 *   -> + "/custom/MyDataSourceConfiguration.java" under org/springframework/boot/docs
 * Verified against all docs: 314 of 316 include-code lines resolve.
 */
@Component
public class IncludeCodeResolver {

    private static final Logger log = LoggerFactory.getLogger(IncludeCodeResolver.class);

    private final Path docsJavaRoot;

    public IncludeCodeResolver(@Value("${rag.docs.code-path}") String codePath) {
        this.docsJavaRoot = Path.of(codePath).toAbsolutePath().normalize()
                .resolve("org/springframework/boot/docs");
    }

    public String resolve(String sectionId, String target) {
        String packagePath = sectionId.replace("-", "").replace('.', '/');
        Path file = docsJavaRoot.resolve(packagePath).resolve(target + ".java");

        if (!Files.exists(file)) {
            // Never crash a 119-file batch over one missing example: warn and continue
            log.warn("include-code not found: {} (section {})", file, sectionId);
            return placeholder(target);
        }
        try {
            return stripLicenseHeader(Files.readString(file));
        } catch (IOException e) {
            log.warn("Could not read {}: {}", file, e.getMessage());
            return placeholder(target);
        }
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

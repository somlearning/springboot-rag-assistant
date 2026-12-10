package com.springdocs.rag.ingestion;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TextCleanerTest {

    // Plain unit test: no Spring context needed, so it runs in milliseconds
    private final TextCleaner cleaner = new TextCleaner();

    @Test
    void javadocClassBecomesSimpleName() {
        String raw = "To configure your own javadoc:javax.sql.DataSource[], define a bean.";
        assertThat(cleaner.clean(raw, Map.of()))
                .isEqualTo("To configure your own DataSource, define a bean.");
    }

    @Test
    void javadocAnnotationGetsAtSign() {
        String raw = "define a javadoc:org.springframework.context.annotation.Bean[format=annotation] of that type";
        assertThat(cleaner.clean(raw, Map.of()))
                .isEqualTo("define a @Bean of that type");
    }

    @Test
    void bareUrlAttributeBecomesWords() {
        String raw = "See the appropriate reference documentation at {url-spring-data-site}.";
        assertThat(cleaner.clean(raw, Map.of()))
                .isEqualTo("See the appropriate reference documentation at spring data site.");
    }
}

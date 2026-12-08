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

    // TODO (your turn): add tests for
    //  1. xref with explicit text:      xref:reference:data/sql.adoc#data.sql.datasource[the DataSource section]
    //  2. xref with empty [] and a title in the map
    //  3. xref whose label contains a javadoc macro (the ORDER MATTERS case)
    //  4. {url-spring-data-site}[Spring Data project page]
    //  5. null input
}

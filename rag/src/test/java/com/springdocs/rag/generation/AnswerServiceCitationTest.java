package com.springdocs.rag.generation;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerServiceCitationTest {

    @Test
    void findsBracketCitations() {
        assertThat(AnswerService.citedNumbers("Set it [1]. Also see [2][3].")).isEqualTo(Set.of(1, 2, 3));
    }

    @Test
    void findsBracketListsWithCommas() {
        assertThat(AnswerService.citedNumbers("This is true [2, 4].")).isEqualTo(Set.of(2, 4));
    }

    @Test
    void findsSourceWordForms() {
        // the q01 answer from the pilot run
        String q01 = "Source 2 explains that you can change the port. Source 4 confirms this.";
        assertThat(AnswerService.citedNumbers(q01)).isEqualTo(Set.of(2, 4));
        assertThat(AnswerService.citedNumbers("See sources 1, 3 and 5.")).isEqualTo(Set.of(1, 3, 5));
        assertThat(AnswerService.citedNumbers("SOURCE 6 says so.")).isEqualTo(Set.of(6));
    }

    @Test
    void mixesBothFormsAndIgnoresNumbersThatAreNotCitations() {
        assertThat(AnswerService.citedNumbers("Use port 8081 [1]. Source 2 agrees.")).isEqualTo(Set.of(1, 2));
        assertThat(AnswerService.citedNumbers("Use port 8081 and Java 21.")).isEqualTo(Set.of());
        assertThat(AnswerService.citedNumbers("The resource 3 is a word, not a source.")).isEqualTo(Set.of());
        assertThat(AnswerService.citedNumbers("")).isEqualTo(Set.of());
    }
}

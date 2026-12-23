package com.springdocs.rag.eval;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QualitySummaryTest {

    private static QualityRecord covered(Integer ragCorrect, Integer plainCorrect, Integer faithful, Boolean citedExpected) {
        return new QualityRecord("q", "paraphrase", "question?", List.of("how-to/pages/x.adoc"),
                "rag answer", "plain answer", ragCorrect, "why", plainCorrect, "why", faithful, "why",
                citedExpected, null, "retrieved");
    }

    private static QualityRecord notCovered(boolean abstained) {
        return new QualityRecord("n", "not_covered", "off topic?", List.of(),
                "answer", null, null, null, null, null, null, null, null, abstained, "none");
    }

    @Test
    void averagesAndRatesAreComputedPerGroup() {
        QualitySummary s = new QualitySummary();
        s.add(covered(5, 4, 5, true));
        s.add(covered(3, 2, 4, false));

        assertThat(s.covered()).isEqualTo(2);
        assertThat(s.ragCorrectAvg()).isEqualTo(4.0);
        assertThat(s.plainCorrectAvg()).isEqualTo(3.0);
        assertThat(s.ragCorrectRate4()).isEqualTo(0.5);
        assertThat(s.plainCorrectRate4()).isEqualTo(0.5);
        assertThat(s.faithfulAvg()).isEqualTo(4.5);
        assertThat(s.citedExpectedRate()).isEqualTo(0.5);
        assertThat(s.unscored()).isEqualTo(0);
    }

    @Test
    void nullScoresAreIgnoredAndCountedAsUnscored() {
        QualitySummary s = new QualitySummary();
        s.add(covered(4, null, 5, true));
        s.add(covered(2, 2, 3, true));

        assertThat(s.plainCorrectAvg()).isEqualTo(2.0);
        assertThat(s.ragCorrectAvg()).isEqualTo(3.0);
        assertThat(s.unscored()).isEqualTo(1);
    }

    @Test
    void notCoveredQuestionsOnlyAffectTheAbstainRate() {
        QualitySummary s = new QualitySummary();
        s.add(notCovered(true));
        s.add(notCovered(false));
        s.add(covered(5, 5, 5, true));

        assertThat(s.notCovered()).isEqualTo(2);
        assertThat(s.covered()).isEqualTo(1);
        assertThat(s.abstainRate()).isEqualTo(0.5);
        assertThat(s.ragCorrectAvg()).isEqualTo(5.0);
    }

    @Test
    void emptySummaryGivesNaNInsteadOfCrashing() {
        QualitySummary s = new QualitySummary();
        assertThat(Double.isNaN(s.ragCorrectAvg())).isTrue();
        assertThat(Double.isNaN(s.abstainRate())).isTrue();
        assertThat(s.csvRow("t", "label", "gen", "judge", 0.0).startsWith("t,label,gen,judge,0,0,,")).isTrue();
    }

    @Test
    void detectsWhenAnAnswerSaysTheDocsDoNotCoverIt() {
        assertThat(QualityUtil.looksLikeAbstention("The documentation excerpts I found don't cover this.")).isTrue();
        assertThat(QualityUtil.looksLikeAbstention("The documentation excerpts I found don\u2019t cover this.")).isTrue();
        assertThat(QualityUtil.looksLikeAbstention("These sources do not cover sourdough bread.")).isTrue();
        assertThat(QualityUtil.looksLikeAbstention("Set server.port in application.yaml [1].")).isFalse();
        assertThat(QualityUtil.looksLikeAbstention(null)).isFalse();
    }

    @Test
    void evenlySpacedPicksFromAcrossTheWholeList() {
        List<Integer> ten = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        assertThat(QualityUtil.evenlySpaced(ten, 5).equals(List.of(1, 3, 5, 7, 9))).isTrue();
        assertThat(QualityUtil.evenlySpaced(ten, 1).equals(List.of(1))).isTrue();
        assertThat(QualityUtil.evenlySpaced(ten, 0).equals(ten)).isTrue();
        assertThat(QualityUtil.evenlySpaced(ten, 10).equals(ten)).isTrue();
        assertThat(QualityUtil.evenlySpaced(ten, 99).equals(ten)).isTrue();
    }

    @Test
    void truncateKeepsOneShortLine() {
        assertThat(QualityUtil.truncate("a\nb", 10)).isEqualTo("a b");
        assertThat(QualityUtil.truncate("abcdef", 3)).isEqualTo("abc...");
        assertThat(QualityUtil.truncate(null, 3)).isEqualTo("");
    }
}

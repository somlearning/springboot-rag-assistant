package com.springdocs.rag.eval;

import com.springdocs.rag.generation.Completion;
import com.springdocs.rag.generation.LlmClient;
import org.junit.jupiter.api.Test;

import java.util.Iterator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** No API is called: a fake LlmClient returns prepared replies. */
class QualityJudgeTest {

    /** Returns the given replies one by one, each counted as 100 tokens in and 20 out. */
    private static LlmClient fake(String... replies) {
        Iterator<String> next = List.of(replies).iterator();
        return new LlmClient() {
            @Override
            public String provider() {
                return "fake";
            }

            @Override
            public String model() {
                return "fake-model";
            }

            @Override
            public Completion complete(String systemPrompt, String userMessage) {
                return new Completion(next.next(), "end_turn", 100, 20);
            }
        };
    }

    @Test
    void parsesPlainJson() {
        QualityJudge.Verdict v = QualityJudge.parse("{\"justification\": \"Matches the reference.\", \"score\": 4}");
        assertThat(v.score()).isEqualTo(4);
        assertThat(v.justification()).isEqualTo("Matches the reference.");
    }

    @Test
    void parsesJsonInsideCodeFenceAndExtraText() {
        QualityJudge.Verdict v = QualityJudge.parse("Here you go:\n```json\n{\"justification\": \"Ok.\", \"score\": 5}\n```");
        assertThat(v.score()).isEqualTo(5);
        assertThat(v.justification()).isEqualTo("Ok.");
    }

    @Test
    void unescapesQuotesAndNewlinesInTheJustification() {
        QualityJudge.Verdict v = QualityJudge.parse("{\"justification\": \"It says \\\"server.port\\\".\\nGood.\", \"score\": 3}");
        assertThat(v.score()).isEqualTo(3);
        assertThat(v.justification()).isEqualTo("It says \"server.port\".\nGood.");
    }

    @Test
    void acceptsScoreBeforeJustificationAndScoreAsText() {
        QualityJudge.Verdict v = QualityJudge.parse("{\"score\": \"2\", \"justification\": \"Wrong version.\"}");
        assertThat(v.score()).isEqualTo(2);
        assertThat(v.justification()).isEqualTo("Wrong version.");
    }

    @Test
    void rejectsScoresThatAreNotWholeNumbersFromOneToFive() {
        assertThat(QualityJudge.parse("{\"justification\": \"x\", \"score\": 0}")).isNull();
        assertThat(QualityJudge.parse("{\"justification\": \"x\", \"score\": 6}")).isNull();
        assertThat(QualityJudge.parse("{\"justification\": \"x\", \"score\": 4.5}")).isNull();
        assertThat(QualityJudge.parse("{\"justification\": \"x\"}")).isNull();
        assertThat(QualityJudge.parse("I think it is good.")).isNull();
        assertThat(QualityJudge.parse(null)).isNull();
    }

    @Test
    void retriesOnceWhenTheFirstReplyIsNotJson() {
        QualityJudge judge = new QualityJudge(fake("Sorry, here is my opinion.", "{\"justification\": \"Fine.\", \"score\": 4}"));
        QualityJudge.Verdict v = judge.correctness("q", "ref", "answer");
        assertThat(v.score()).isEqualTo(4);
        assertThat(judge.calls()).isEqualTo(2);
    }

    @Test
    void givesUpAfterTwoBadRepliesWithANullScore() {
        QualityJudge judge = new QualityJudge(fake("nope", "still nope"));
        QualityJudge.Verdict v = judge.faithfulness("q", "sources", "answer");
        assertThat(v.score()).isNull();
        assertThat(v.justification().startsWith("JUDGE_PARSE_FAILED")).isTrue();
        assertThat(judge.calls()).isEqualTo(2);
    }

    @Test
    void countsTokensAcrossCalls() {
        QualityJudge judge = new QualityJudge(fake(
                "{\"justification\": \"a\", \"score\": 5}",
                "{\"justification\": \"b\", \"score\": 3}"));
        judge.correctness("q", "ref", "answer");
        judge.faithfulness("q", "sources", "answer");
        assertThat(judge.calls()).isEqualTo(2);
        assertThat(judge.inputTokens()).isEqualTo(200);
        assertThat(judge.outputTokens()).isEqualTo(40);
    }
}

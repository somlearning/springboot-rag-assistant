package com.springdocs.rag.eval;

import com.springdocs.rag.generation.AnswerService;
import com.springdocs.rag.generation.ClaudeClient;
import com.springdocs.rag.generation.Completion;
import com.springdocs.rag.retrieval.SearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Answer-quality eval. Run with: --rag.eval.quality.enabled=true --rag.eval.quality.label=my-label
 * Start small:                   --rag.eval.quality.limit=10
 *
 * For every question in the eval set (rag.eval.set):
 *   covered questions:
 *     1. RAG answer    = AnswerService.generate(): retrieve 6 chunks, answer from them (the real app path)
 *     2. Plain answer  = the SAME model, with only the question (no retrieval)
 *     3. A Claude judge grades both answers for correctness against the expected docs page, and grades the
 *        RAG answer for faithfulness to the chunks it was given
 *     4. Plain code checks whether the RAG answer cited a chunk from an expected page
 *   not_covered questions:
 *     only the RAG answer, plus a check that it says "the docs don't cover this"
 *
 * Cost control: Cohere calls per covered question = 3 (embed + RAG answer + plain answer), per not_covered = 2.
 * Claude judge calls = 3 per covered question. The run stops by itself when the estimated judge cost passes
 * rag.eval.quality.max-cost-usd.
 */
@Component
@ConditionalOnProperty(name = "rag.eval.quality.enabled", havingValue = "true")
public class AnswerQualityRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(AnswerQualityRunner.class);
    private static final int MAX_REFERENCE_CHUNKS = 3;

    private final AnswerService answers;
    private final JdbcClient jdbc;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final QualityJudge judge;
    private final String judgeModel;
    private final double priceInPerMtok;
    private final double priceOutPerMtok;
    private final double maxCostUsd;
    private final String label;
    private final int limit;
    private final long delayMs;
    private final Path evalSet;
    private final Path resultsDir;
    private final String version;

    public AnswerQualityRunner(AnswerService answers,
                               JdbcClient jdbc,
                               RestClient.Builder restClientBuilder,
                               @Value("${rag.claude.api-key:}") String apiKey,
                               @Value("${rag.claude.base-url:https://api.anthropic.com}") String baseUrl,
                               @Value("${rag.eval.quality.judge.model:claude-sonnet-5-5}") String judgeModel,
                               @Value("${rag.eval.quality.judge.max-tokens:2048}") int judgeMaxTokens,
                               @Value("${rag.eval.quality.judge.effort:low}") String judgeEffort,
                               @Value("${rag.eval.quality.judge.price-in-per-mtok:2.0}") double priceInPerMtok,
                               @Value("${rag.eval.quality.judge.price-out-per-mtok:10.0}") double priceOutPerMtok,
                               @Value("${rag.eval.quality.max-cost-usd:2.0}") double maxCostUsd,
                               @Value("${rag.eval.quality.label:quality}") String label,
                               @Value("${rag.eval.quality.limit:0}") int limit,
                               @Value("${rag.eval.quality.delay-ms:3000}") long delayMs,
                               @Value("${rag.eval.set:eval/eval-set.jsonl}") String evalSet,
                               @Value("${rag.eval.results-dir:eval/results}") String resultsDir,
                               @Value("${rag.docs.version}") String version) {
        if (apiKey.isBlank()) {
            throw new IllegalStateException("The judge needs ANTHROPIC_API_KEY: add it to .env, then start from the project root");
        }
        this.answers = answers;
        this.jdbc = jdbc;
        // The judge is a second, separate Claude client. It is built by hand (not a Spring bean), so it never
        // clashes with the generator, which stays whatever rag.llm.provider says (cohere by default).
        this.judge = new QualityJudge(new ClaudeClient(restClientBuilder, apiKey, baseUrl, judgeModel, judgeMaxTokens, judgeEffort));
        this.judgeModel = judgeModel;
        this.priceInPerMtok = priceInPerMtok;
        this.priceOutPerMtok = priceOutPerMtok;
        this.maxCostUsd = maxCostUsd;
        this.label = label;
        this.limit = limit;
        this.delayMs = delayMs;
        this.evalSet = Path.of(evalSet);
        this.resultsDir = Path.of(resultsDir);
        this.version = version;
    }

    @Override
    public void run(String... args) throws Exception {
        List<EvalQuestion> chosen = QualityUtil.evenlySpaced(load(), limit);
        String generator = answers.generatorName();
        log.info("Quality eval '{}': {} questions, generator={}, judge={}, max judge cost ${}",
                label, chosen.size(), generator, judgeModel, maxCostUsd);

        Files.createDirectories(resultsDir);
        String stamp = Instant.now().toString().replace(':', '-').replaceAll("\\..*$", "");
        Path out = resultsDir.resolve("quality-" + label + "-" + stamp + ".jsonl");
        QualitySummary summary = new QualitySummary();

        for (int i = 0; i < chosen.size(); i++) {
            EvalQuestion q = chosen.get(i);
            if (costUsd() >= maxCostUsd) {
                log.warn("Stopping early: estimated judge cost ${} reached the limit ${} (rag.eval.quality.max-cost-usd)",
                        fmt(costUsd()), maxCostUsd);
                break;
            }
            QualityRecord rec;
            try {
                rec = q.notCovered() ? evaluateNotCovered(q) : evaluateCovered(q);
            } catch (RuntimeException e) {
                log.error("{} failed and is skipped: {}", q.id(), e.toString());
                continue;
            }
            summary.add(rec);
            Files.writeString(out, mapper.writeValueAsString(rec) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            log.info("{} [{}] ragCorrect={} plainCorrect={} faithful={} citedExpected={} abstained={} | judge cost so far ${}",
                    rec.id(), rec.type(), rec.ragCorrect(), rec.plainCorrect(), rec.faithful(),
                    rec.citedExpected(), rec.abstained(), fmt(costUsd()));
            if (i < chosen.size() - 1 && !pause()) {
                break;
            }
        }

        summary.report(label, generator, judgeModel, judge.calls(), judge.inputTokens(), judge.outputTokens(), costUsd())
                .forEach(log::info);
        log.info("Per-question results with the judge's reasons: {}", out);
        appendHistory(summary.csvRow(Instant.now().toString(), label, generator, judgeModel, costUsd()));
    }

    private QualityRecord evaluateCovered(EvalQuestion q) {
        AnswerService.Generated rag = answers.generate(q.question());
        Completion plain = answers.generatePlain(q.question());
        List<SearchResult> results = rag.results();

        // Reference = the retrieved chunks that come from an expected page (free: no extra Cohere call).
        List<String> reference = new ArrayList<>();
        for (SearchResult r : results) {
            if (reference.size() < MAX_REFERENCE_CHUNKS && q.expected().contains(EvalRunner.pageOf(r.url()))) {
                reference.add(r.content());
            }
        }
        String referenceFrom = "retrieved";
        if (reference.isEmpty()) {
            reference = firstChunksOf(q.expected());
            referenceFrom = reference.isEmpty() ? "none" : "page-start";
        }

        QualityJudge.Verdict ragCorrect = null;
        QualityJudge.Verdict plainCorrect = null;
        if (reference.isEmpty()) {
            log.warn("{}: no reference text found for {}: correctness is not scored", q.id(), q.expected());
        } else {
            String referenceText = String.join("\n\n---\n\n", reference);
            ragCorrect = judge.correctness(q.question(), referenceText, rag.completion().text());
            plainCorrect = judge.correctness(q.question(), referenceText, plain.text());
        }
        QualityJudge.Verdict faithful = judge.faithfulness(q.question(), formatSources(results), rag.completion().text());

        boolean citedExpected = rag.cited().stream()
                .filter(n -> n >= 1 && n <= results.size())
                .anyMatch(n -> q.expected().contains(EvalRunner.pageOf(results.get(n - 1).url())));

        return new QualityRecord(q.id(), q.type(), q.question(), q.expected(),
                rag.completion().text(), plain.text(),
                score(ragCorrect), why(ragCorrect), score(plainCorrect), why(plainCorrect),
                score(faithful), why(faithful),
                citedExpected, null, referenceFrom);
    }

    private QualityRecord evaluateNotCovered(EvalQuestion q) {
        AnswerService.Generated rag = answers.generate(q.question());
        boolean abstained = QualityUtil.looksLikeAbstention(rag.completion().text());
        return new QualityRecord(q.id(), q.type(), q.question(), q.expected(),
                rag.completion().text(), null,
                null, null, null, null, null, null,
                null, abstained, "none");
    }

    /** Same shape as the prompt AnswerService sends, so the judge sees what the generator saw. */
    private static String formatSources(List<SearchResult> results) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < results.size(); i++) {
            SearchResult r = results.get(i);
            sb.append("<source id=\"").append(i + 1).append("\" title=\"").append(r.breadcrumb()).append("\">\n")
              .append(r.content()).append("\n</source>\n");
        }
        return sb.toString();
    }

    /** Fallback when retrieval found nothing from an expected page: the first chunks of that page. */
    private List<String> firstChunksOf(List<String> expectedPages) {
        if (expectedPages.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT content FROM doc_chunk
                        WHERE version = :version AND source_path IN (:paths)
                        ORDER BY source_path, chunk_index
                        LIMIT 3
                        """)
                .param("version", version)
                .param("paths", expectedPages)
                .query(String.class)
                .list();
    }

    private double costUsd() {
        return judge.inputTokens() * priceInPerMtok / 1_000_000.0 + judge.outputTokens() * priceOutPerMtok / 1_000_000.0;
    }

    /** Waits between questions so the Cohere trial key's per-minute limits are not hit. False if interrupted. */
    private boolean pause() {
        try {
            Thread.sleep(delayMs);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private List<EvalQuestion> load() throws Exception {
        return Files.readAllLines(evalSet).stream()
                .filter(line -> !line.isBlank())
                .map(line -> mapper.readValue(line, EvalQuestion.class))
                .toList();
    }

    private void appendHistory(String row) throws Exception {
        Path history = resultsDir.resolve("quality-history.csv");
        if (Files.notExists(history)) {
            Files.writeString(history, QualitySummary.csvHeader(), StandardOpenOption.CREATE);
        }
        Files.writeString(history, row, StandardOpenOption.APPEND);
    }

    private static Integer score(QualityJudge.Verdict v) {
        return v == null ? null : v.score();
    }

    private static String why(QualityJudge.Verdict v) {
        return v == null ? null : v.justification();
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.3f", v);
    }
}

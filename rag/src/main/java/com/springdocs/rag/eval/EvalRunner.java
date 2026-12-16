package com.springdocs.rag.eval;

import com.springdocs.rag.retrieval.VectorSearchService;
import com.springdocs.rag.retrieval.SearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Retrieval eval. Run with: --rag.eval.enabled=true --rag.eval.label=vector-baseline
 * Metrics are chunk-rank based: rank = position of the first retrieved chunk whose source_path is in "expected".
 * not_covered questions are skipped (no retrieval call, excluded from hit@k and MRR).
 * A per-type breakdown is logged to the console only, so history.csv keeps its columns.
 */
@Component
@ConditionalOnProperty(name = "rag.eval.enabled", havingValue = "true")
public class EvalRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);
    private static final int[] KS = {1, 3, 5, 10};
    private static final int MAX_K = 10;
    private static final String[] MODULES = {"how-to", "reference"};

    private final VectorSearchService vectorSearchService;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final String label;
    private final Path evalSet;
    private final Path history;

    public EvalRunner(VectorSearchService vectorSearchService,
                      @Value("${rag.eval.label:unlabeled}") String label,
                      @Value("${rag.eval.set:eval/eval-set.jsonl}") String evalSet,
                      @Value("${rag.eval.history:eval/results/history.csv}") String history) {
        this.vectorSearchService = vectorSearchService;
        this.label = label;
        this.evalSet = Path.of(evalSet);
        this.history = Path.of(history);
    }

    @Override
    public void run(String... args) throws Exception {
        List<EvalQuestion> all = load();
        List<EvalQuestion> covered = all.stream().filter(q -> !q.notCovered()).toList();
        log.info("Eval '{}': {} questions ({} covered, {} not_covered skipped)",
                label, all.size(), covered.size(), all.size() - covered.size());

        int[] hits = new int[KS.length];
        double rrSum = 0;
        Map<String, Tally> byType = new TreeMap<>();
        for (EvalQuestion q : covered) {
            List<String> sources = search(q.question());
            int rank = rankOf(q, sources);
            for (int i = 0; i < KS.length; i++) {
                if (rank > 0 && rank <= KS[i]) hits[i]++;
            }
            if (rank > 0) rrSum += 1.0 / rank;
            byType.computeIfAbsent(String.valueOf(q.type()), t -> new Tally()).add(rank);
            if (rank != 1) {
                log.warn("{} [{}] rank={} \"{}\" expected={} top3={}", q.id(), q.type(),
                        rank == 0 ? "MISS" : rank, q.question(), q.expected(), sources.stream().limit(3).toList());
            }
        }

        int n = covered.size();
        StringBuilder row = new StringBuilder()
                .append(Instant.now()).append(',').append(label).append(',').append(n);
        for (int h : hits) row.append(',').append(fmt((double) h / n));
        row.append(',').append(fmt(rrSum / n)).append('\n');
        appendHistory(row.toString());

        log.info("Eval '{}' done: hit@1={} hit@3={} hit@5={} hit@10={} MRR@{}={}", label,
                fmt((double) hits[0] / n), fmt((double) hits[1] / n), fmt((double) hits[2] / n),
                fmt((double) hits[3] / n), MAX_K, fmt(rrSum / n));
        byType.forEach((type, t) -> log.info("  {} (n={}): hit@1={} hit@3={} MRR@{}={}", type, t.n,
                fmt((double) t.hit1 / t.n), fmt((double) t.hit3 / t.n), MAX_K, fmt(t.rrSum / t.n)));
    }

    private static final class Tally {
        int n;
        int hit1;
        int hit3;
        double rrSum;

        void add(int rank) {
            n++;
            if (rank == 1) hit1++;
            if (rank > 0 && rank <= 3) hit3++;
            if (rank > 0) rrSum += 1.0 / rank;
        }
    }

    /** Only place that knows the retriever's result type. Returns each chunk's page path (source_path form). */
    private List<String> search(String question) {
        List<SearchResult> results = vectorSearchService.search(question, MAX_K);
        return results.stream().map(r -> pageOf(r.url())).toList();
    }

    /**
     * Rebuilds the source_path from a chunk URL (SearchResult has no source path field).
     * ".../spring-boot/how-to/data-access.html#anchor" -> "how-to/pages/data-access.adoc"
     */
    static String pageOf(String url) {
        int hash = url.indexOf('#');
        String u = hash >= 0 ? url.substring(0, hash) : url;
        for (String module : MODULES) {
            int i = u.indexOf("/" + module + "/");
            if (i >= 0) {
                String rest = u.substring(i + module.length() + 2).replaceFirst("\\.html$", ".adoc");
                return module + "/pages/" + rest;
            }
        }
        return u;   // unrecognised URL: will simply never match, and shows up in the miss log
    }

    /** 1-based rank of the first chunk from an acceptable page, or 0 if none in the top MAX_K. */
    private static int rankOf(EvalQuestion q, List<String> sources) {
        for (int i = 0; i < sources.size(); i++) {
            if (q.expected().contains(sources.get(i))) return i + 1;
        }
        return 0;
    }

    private List<EvalQuestion> load() throws Exception {
        return Files.readAllLines(evalSet).stream()
                .filter(line -> !line.isBlank())
                .map(line -> mapper.readValue(line, EvalQuestion.class))
                .toList();
    }

    private void appendHistory(String row) throws Exception {
        Files.createDirectories(history.toAbsolutePath().getParent());
        if (Files.notExists(history)) {
            Files.writeString(history, "timestamp,label,questions,hit@1,hit@3,hit@5,hit@10,mrr@10\n",
                    StandardOpenOption.CREATE);
        }
        Files.writeString(history, row, StandardOpenOption.APPEND);
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }
}

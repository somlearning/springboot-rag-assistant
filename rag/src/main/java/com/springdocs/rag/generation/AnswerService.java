package com.springdocs.rag.generation;

import com.springdocs.rag.retrieval.SearchResult;
import com.springdocs.rag.retrieval.VectorSearchService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
/**
 * The "RAG" in one place: Retrieve chunks -> Augment the prompt with them -> Generate an answer.
 */
@Service
public class AnswerService {
    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);
    // Rules for Claude. The key ones: use ONLY the sources, cite them, and say so when the answer isn't there.
    static final String SYSTEM_PROMPT = """
            You are a Spring Boot documentation assistant. You answer questions about Spring Boot %s.

            Rules:
            1. Answer ONLY from the numbered sources provided in <sources>. Do not use outside knowledge,
               even if you know the answer.
            2. Cite the sources you use with their number in square brackets, e.g. [1] or [2][3],
               right after the sentence they support. Always use this bracket form; never write
               "Source 2" or "Sources 2 and 4" in the text.
            3. If the sources do not contain the answer, say exactly that ("The documentation excerpts I found
               don't cover this.") and, if useful, mention which related topics the sources do cover.
               Never guess or invent property names, classes, or configuration.
            4. Keep code and configuration exactly as written in the sources, in fenced code blocks.
            5. Be concise: a direct answer first, then the relevant details.
            """;

    // Baseline for the answer-quality eval ONLY: same model, same version hint, but no sources and no citation rules.
    static final String PLAIN_SYSTEM_PROMPT = """
            You are a Spring Boot documentation assistant. You answer questions about Spring Boot %s.
            Be concise: a direct answer first, then the relevant details.
            """;

    // The model should write [1] or [2][3]. Some answers still say "Source 2" or "Sources 2 and 4",
    // or "[2, 3]", so accept those forms too (the prompt asks for brackets, the parser is forgiving).
    private static final Pattern CITATION = Pattern.compile(
            "\\[(\\d+(?:\\s*,\\s*\\d+)*)]"
                    + "|\\bSources?\\s+(\\d+(?:\\s*(?:,|and|&)\\s*\\d+)*)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private final VectorSearchService searchService;
    private final LlmClient llm;
    private final int topK;
    private final String docsVersion;

    public AnswerService(VectorSearchService searchService,
                         LlmClient llm,                       // whichever provider is configured
                         @Value("${rag.retrieval.top-k:6}") int topK,
                         @Value("${rag.docs.version}") String docsVersion) {
        this.searchService = searchService;
        this.llm = llm;
        this.topK = topK;
        this.docsVersion = docsVersion;
        log.info(">>> AnswerService created, provider={}, model={}", llm.provider(), llm.model());
    }

    public AskResponse ask(String question) {
        long start = System.currentTimeMillis();
        log.info("ask received: \"{}\" (provider={})", question, llm.provider());
        // 1. Retrieve
        List<SearchResult> results = searchService.search(question, topK);

        // 2. Augment: number the sources so Claude can cite them
        String userMessage = buildUserMessage(question, results);

        // 3. Generate
        Completion completion = llm.complete(SYSTEM_PROMPT.formatted(docsVersion), userMessage);

        // Which source numbers did the answer actually cite?
        Set<Integer> cited = citedNumbers(completion.text());
        List<AskResponse.Source> sources = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) {
            SearchResult r = results.get(i);
            sources.add(new AskResponse.Source(i + 1, r.breadcrumb(), r.url(), r.score(), cited.contains(i + 1)));
        }
        log.info("ask \"{}\" -> provider={} model={} | {} sources, cited {} | tokens in/out {}/{} | {} ms",
                question, llm.provider(), llm.model(), results.size(), cited,
                completion.inputTokens(), completion.outputTokens(), System.currentTimeMillis() - start);

        return new AskResponse(
                question,
                completion.text(),
                sources,
                llm.provider(),
                llm.model(),
                completion.inputTokens(),
                completion.outputTokens(),
                System.currentTimeMillis() - start);
    }

    /** Everything one RAG answer is made of. Used by the answer-quality eval, which needs the chunks too. */
    public record Generated(List<SearchResult> results, Completion completion, Set<Integer> cited) {
    }

    /** Same steps as ask(): retrieve, augment, generate. But it also returns the retrieved chunks. */
    public Generated generate(String question) {
        List<SearchResult> results = searchService.search(question, topK);
        Completion completion = llm.complete(SYSTEM_PROMPT.formatted(docsVersion), buildUserMessage(question, results));
        return new Generated(results, completion, citedNumbers(completion.text()));
    }

    /** Baseline for the answer-quality eval: the same model answers with NO retrieval and NO sources. */
    public Completion generatePlain(String question) {
        return llm.complete(PLAIN_SYSTEM_PROMPT.formatted(docsVersion), question);
    }

    /** For eval reports, e.g. "cohere/command-a-plus-05-2026". */
    public String generatorName() {
        return llm.provider() + "/" + llm.model();
    }

    /**
     * Sources go in XML-style tags: a clear boundary between "material to use" and "the question",
     * which also makes it harder for text inside a chunk to be mistaken for instructions.
     */
    static String buildUserMessage(String question, List<SearchResult> results) {
        StringBuilder sb = new StringBuilder("<sources>\n");
        for (int i = 0; i < results.size(); i++) {
            SearchResult r = results.get(i);
            sb.append("<source id=\"").append(i + 1).append("\" title=\"").append(r.breadcrumb()).append("\">\n")
                    .append(r.content()).append("\n</source>\n");
        }
        sb.append("</sources>\n\n<question>\n").append(question).append("\n</question>");
        return sb.toString();
    }

    static Set<Integer> citedNumbers(String answer) {
        Set<Integer> numbers = new TreeSet<>();
        Matcher m = CITATION.matcher(answer);
        while (m.find()) {
            String group = m.group(1) != null ? m.group(1) : m.group(2);
            Matcher digits = DIGITS.matcher(group);
            while (digits.find()) {
                numbers.add(Integer.parseInt(digits.group()));
            }
        }
        return numbers;
    }
}

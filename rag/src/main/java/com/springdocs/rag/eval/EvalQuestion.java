package com.springdocs.rag.eval;

import java.util.List;

/** One line of eval/eval-set.jsonl. expected = acceptable source_path values (empty for not_covered). */
public record EvalQuestion(String id, String type, String question, List<String> expected) {

    public EvalQuestion {
        expected = expected == null ? List.of() : expected;
    }

    public boolean notCovered() {
        return "not_covered".equals(type);
    }
}

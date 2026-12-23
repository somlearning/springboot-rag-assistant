package com.springdocs.rag.eval;

import java.util.List;

/**
 * One line of eval/results/quality-LABEL-TIMESTAMP.jsonl: everything about one question, so you can
 * re-read the answers and the judge's reasons later. A null score means "not applicable" or "the judge failed".
 *
 * @param ragCorrect    1-5, judge's score for the RAG answer compared with the reference docs text
 * @param plainCorrect  1-5, same for the plain answer (same model, no retrieval)
 * @param faithful      1-5, are the RAG answer's claims supported by the chunks it was given
 * @param citedExpected did the RAG answer cite at least one chunk from an expected page (no judge needed)
 * @param abstained     not_covered questions only: did the RAG answer say the docs don't cover it
 * @param referenceFrom "retrieved" = reference text came from retrieved chunks of the expected page,
 *                      "page-start" = fallback to the first chunks of the expected page, "none" = no reference found
 */
public record QualityRecord(String id,
                            String type,
                            String question,
                            List<String> expected,
                            String ragAnswer,
                            String plainAnswer,
                            Integer ragCorrect,
                            String ragCorrectWhy,
                            Integer plainCorrect,
                            String plainCorrectWhy,
                            Integer faithful,
                            String faithfulWhy,
                            Boolean citedExpected,
                            Boolean abstained,
                            String referenceFrom) {
}

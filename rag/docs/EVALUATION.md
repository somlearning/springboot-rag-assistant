# Evaluation

Two separate checks: does retrieval find the right page, and is the final answer good?

The evaluation set has 50 questions: 45 that the docs cover (32 paraphrased, 13 exact) and 5 that they do not.

## 1. Retrieval

| Metric | Score | Meaning |
|---|---|---|
| hit@1 | 0.844 | The top result was correct |
| hit@3 | 1.000 | A correct result was in the top 3 |
| MRR | 0.915 | Average of 1 / rank of the first correct result |

Measured on the 45 covered questions. Run it with `--rag.eval.enabled=true` (off by default).

## 2. Answer quality (LLM judge)

Each question goes through two paths: the full RAG pipeline, and the same Cohere model with no retrieval ("plain"). Claude (`claude-sonnet-5-5`) acts as the judge. It scores each answer from 1 to 5 against the expected docs page and gives a written reason.

| Measure | RAG | Plain model |
|---|---|---|
| Correctness, average (1 to 5) | **4.05** | 2.33 |
| Scored 4 or 5 | **82%** | 8% |
| RAG better / same / worse than plain | 37 / 1 / 1 | |

Compared on 39 questions. In 6 of the 45 covered questions the plain model returned an empty answer, so those are left out of this comparison. RAG scored 4.04 on all 45.

Checks on the RAG answers only (45 covered questions, 5 not covered):

| Check | Result |
|---|---|
| Faithfulness to the retrieved sources (1 to 5, average) | 4.27 |
| Cited a chunk from an expected page | 45 of 45 |
| Said "the documentation excerpts don't cover this" on the 5 out-of-scope questions | 5 of 5 |

What the judge found: the plain model gets the general idea but often gives details from older Spring versions (for example `WebSecurityConfigurerAdapter`, Spring Cloud Sleuth, or old property names). RAG answers from the 4.1.3 docs.

Known weak spots:
- Exact-lookup questions can fail. For `spring.main.web-application-type` the answer said the docs do not cover it, although they do.
- In 8 of 45 answers the model added a detail that was not in its sources (faithfulness 3).

How to run it (about 17 minutes and about $1.00 of Claude credit for all 50 questions; needs `ANTHROPIC_API_KEY` in `.env`):

```bash
java -jar target/*.jar --rag.eval.quality.enabled=true --rag.eval.quality.label=full
```

Add `--rag.eval.quality.limit=10` for a quick check. Results, with the judge's reasons, are written to `eval/results/`.


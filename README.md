# Spring Boot Docs Assistant: Answers with Citations

Ask questions about the Spring Boot 4.1.3 reference docs and get answers **with citations**.

**Evaluated, not just built:** retrieval finds the right docs page first try 84% of the time (hit@1 0.84, MRR 0.92), and an LLM judge scores its answers 4.0 out of 5, against 2.2 for the same model without retrieval. See **Evaluation**.

This is a RAG (Retrieval-Augmented Generation) app: it first finds the relevant parts of the docs, then asks an LLM to answer using those parts.

![Answer with citations](rag/docs/screenshot.png)

## Features

- **Answers with citations:** numbered markers like [1] in the answer link to the exact docs section.
- **Source list:** shows which retrieved sections the answer actually cited, and which it did not, with a similarity score for each.
- **Transparent runs:** every answer shows the provider, model, latency and token counts.
- **Switchable LLM:** `cohere` (default), `claude` or `ollama`, set in one config line.
- **Evaluation:** retrieval metrics (hit@k, MRR) and an LLM-judged answer-quality score, on 50 test questions (see **Evaluation**).
- **Abuse protection:** per-IP and daily request limits (see **Design trade-offs**).
- **UI:** React + TypeScript, example questions, loading timer with cancel, light and dark mode, works on phones.

## Architecture

```mermaid
flowchart TB
    subgraph index["Indexing (run once)"]
        direction LR
        docs[Spring Boot docs] --> ing[Parse and chunk] --> emb[Embed]
    end

    subgraph ask["Question answering (each request)"]
        direction LR
        ui[React UI] --> limit[Rate limit] --> ret[Retrieval] --> gen[Generation] --> ans([Answer with citations])
    end

    db[(PostgreSQL + pgvector)]
    cohere{{Cohere Embed}}
    llm{{"LLM: Cohere, Claude or Ollama"}}

    emb -- store vectors --> db
    ret <-- vector search --> db
    emb -.-> cohere
    ret -.-> cohere
    gen -.-> llm
```

Solid lines show data flow. Dotted lines show model calls.

| Package (`com.springdocs.rag.*`) | Job |
|---|---|
| `ingestion` | Read the docs and split them into chunks (1029 chunks) |
| `embedding` | Turn text into vectors with Cohere |
| `store` | Save and query vectors in pgvector |
| `retrieval` | `GET /api/search`: find the closest chunks |
| `generation` | `POST /api/ask`: answer from those chunks. Providers: `cohere` (default), `claude`, `ollama` |
| `eval` | Measure retrieval quality |
| `web` | Rate limiting |

**Stack:** Java 21, Spring Boot 4.1.3 (Maven), PostgreSQL 18 + pgvector, Flyway, React 19 + TypeScript (Vite).

## How to run

You need JDK 21, Git, Docker Desktop and a Cohere API key (embeddings need it whichever LLM you pick).

```bash
# 1. Clone the Spring Boot docs into documentation/ (see the setup guide for the exact path)
# 2. Create .env in the project root (DB_PASSWORD, COHERE_API_KEY, DOCS_SOURCE_PATH)
docker compose up -d                                   # database
./mvnw clean package                                   # build (also builds the UI)
java -jar target/*.jar --rag.ingestion.enabled=true    # load the docs, first time only (expect 1029 chunks)
java -jar target/*.jar                                 # run, then open http://localhost:8080
```

Start the app from the project root, because that is where `.env` is read.

Full steps, the `.env` file, IntelliJ setup, troubleshooting and the configuration table are in **[SETUP.md](rag/docs/SETUP.md)**.

## Evaluation

Two checks on a set of 50 questions (45 the docs cover, 5 they do not): does retrieval find the right page, and is the final answer good?

| Check | Result |
|---|---|
| Retrieval: right page ranked first (hit@1) | 0.844 |
| Retrieval: right page in the top 3 (hit@3) | 1.000 |
| Retrieval: MRR | 0.915 |
| Answer correctness, judged by Claude (1 to 5): RAG vs the same model without retrieval | **4.05** vs 2.33 |
| Answers scored 4 or 5 | **82%** vs 8% |
| Faithfulness to the retrieved sources (1 to 5) | 4.27 |
| Cited a chunk from an expected page | 45 of 45 |
| Correctly said "the docs don't cover this" on the 5 out-of-scope questions | 5 of 5 |

The plain model gets the idea but often uses details from older Spring versions (`WebSecurityConfigurerAdapter`, Sleuth, old property names). RAG answers from the 4.1.3 docs.

Weak spots: exact-lookup questions can fail (one answer said the docs do not cover `spring.main.web-application-type`, although they do), and in 8 of 45 answers the model added a detail that was not in its sources.

Run it with `--rag.eval.quality.enabled=true` (about 17 minutes and $1 of Claude credit). Method, the comparison on 39 questions, and the commands are in **[EVALUATION.md](rag/docs/EVALUATION.md)**. The design is in **[ARCHITECTURE.md](ARCHITECTURE.md)**.

## Design trade-offs

| Choice | Why | Cost |
|---|---|---|
| pgvector instead of a separate vector database | One database for vectors and app data; simple to run | May need index tuning or another store at much larger scale |
| Per-IP limit (5/min) in memory, fixed window | Simple, no extra infrastructure | Resets on restart, not shared between instances, allows a short burst at the window edge |
| Global limit (10/day) in PostgreSQL (`api_usage`, atomic upsert) | Survives restarts and is safe with concurrent requests | One database write per counted request; one user can use up the whole day |
| Client IP from `CF-Connecting-IP` | Gives the real visitor IP behind Cloudflare | Can be faked if the app is reachable without Cloudflare |
| Switchable LLM provider | Compare models and avoid lock-in | More code paths to test |

Logs mask client IP addresses.

## Live demo

There is no always-on public site. The app uses a free Cohere trial key, and Cohere does not allow trial keys for production use. So the demo is **available on request**: I start the app on my own machine and share a temporary link (Cloudflare Quick Tunnel) with you.

To see it without a live link, use the screenshots and run the app yourself (see **How to run**).

For a public deployment you need a Cohere production key. Then a host such as Render with Neon would work, and no code change would be needed.

## Limitations

- Covers only the `how-to` and `reference` modules of the Spring Boot 4.1.3 docs.
- Uses a Cohere trial key (1,000 calls/month), so it is not offered as an always-on public service.
- The answer-quality scores are rough: 45 questions, one judge, and scores can vary slightly between runs.
- The judge compares answers with the same docs text that RAG was given, so this measures "correct for the 4.1.3 docs", not general model quality.
- The questions were written from the docs, so they are easier than real user questions.

## Next

- Fix the weak spots the evaluation found (exact-lookup misses, details added beyond the sources)
- Java MCP server

## Disclaimer

Independent personal project, not affiliated with or endorsed by the Spring project or Broadcom. "Spring" and "Spring Boot" are trademarks of their owners.Spring Boot documentation is © its authors, Apache License 2.0.

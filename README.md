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

### You need
- JDK 21
- Git
- Docker Desktop
- A Cohere API key (needed for embeddings, whichever LLM you choose)

### 1. Get the Spring Boot docs

The app reads the `.adoc` files from the Spring Boot source. Clone it **inside the project**, in a folder called `documentation/`:

```bash
mkdir documentation
cd documentation
git clone --depth 1 --branch v4.1.3 https://github.com/spring-projects/spring-boot.git
cd ..
```

`documentation/` is in `.gitignore`, so it is not committed. Check that this folder exists:

```
documentation/spring-boot/documentation/spring-boot-docs/src/docs/antora/modules
```

### 2. Create `.env` in the project root

The project root is the folder that contains `pom.xml`.

```properties
DB_USERNAME=rag
DB_PASSWORD=rag
COHERE_API_KEY=your-key
ANTHROPIC_API_KEY=your-key
# absolute path to the folder that CONTAINS spring-boot-docs
DOCS_SOURCE_PATH=/full/path/to/project/documentation/spring-boot/documentation
```

- One `KEY=value` per line. No quotes, no spaces around `=`, no `export`.
- `ANTHROPIC_API_KEY` is used only by the `claude` provider.
- `rag` / `rag` is for local development only. Never commit `.env`.

### 3. Start the database

```bash
docker compose up -d
```

PostgreSQL 18 with pgvector 0.8.6 on port `5433`. Compose reads `DB_PASSWORD` from `.env` and stops if it is missing. Flyway creates the tables when the app starts.

### 4. Build

```bash
./mvnw clean package
```

Maven also builds the React UI (folder `ragUI`) into the jar.

### 5. Load the docs (first time only)

Start the app **from the project root** (that is where `.env` is read) with ingestion turned on:

```bash
java -jar target/*.jar --rag.ingestion.enabled=true
```

It parses the docs, splits them into chunks, embeds them with Cohere and stores them. This uses part of your Cohere quota, so run it once. Stop the app with Ctrl+C when it finishes.

Check the result: list the tables, then count the rows in the chunks table. Expect **1029**.

```bash
docker compose exec postgres psql -U rag -d springdocs_rag -c "\dt"
```

### 6. Run

```bash
java -jar target/*.jar
```

- UI: http://localhost:8080
- Health: http://localhost:8080/actuator/health (shows only UP or DOWN)

### Running from IntelliJ

Open **Run → Edit Configurations** and set **Working directory** to the project root. Then `.env` is found without any environment variables.

### Troubleshooting

| Problem | Cause and fix |
|---|---|
| `Error creating bean with name 'cohereEmbeddingClient'` | `COHERE_API_KEY` was not found. Put `.env` in the project root and start the app from there. Look for `Could not resolve placeholder` in the last `Caused by` line. |
| App starts but loads no docs | `DOCS_SOURCE_PATH` is wrong. It must contain `spring-boot-docs/src/docs/antora/modules`. |
| `docker compose` says `DB_PASSWORD` is required | `.env` is missing or has no `DB_PASSWORD`. |
| `password authentication failed` | The database volume was created with another password. `docker compose down -v` deletes the data, then start again from step 3. |
| `Connection refused` on port 5433 | The database is not running. Run `docker compose up -d`. |
| `./mvnw: Permission denied` | Run `chmod +x mvnw`. |

## Configuration

Set in `application.yaml`.

| Setting | Default | Meaning |
|---|---|---|
| `rag.llm.provider` | `cohere` | `cohere`, `claude` or `ollama` |
| `rag.retrieval.top-k` | `6` | Chunks returned by retrieval |
| `rag.chunking.max-tokens` | `500` | Maximum chunk size |
| `rag.chunking.overlap-max-tokens` | `120` | Maximum overlap between chunks |

| Use | Model |
|---|---|
| Embed documents | `embed-v5.0-pro` (1024 dimensions) |
| Embed questions | `embed-v5.0-fast` |
| Answer: `cohere` | `command-a-plus-05-2026` |
| Answer: `claude` | `claude-sonnet-5-5` |
| Answer: `ollama` | `qwen3:8b` |

## Evaluation

Two separate checks: does retrieval find the right page, and is the final answer good?

The evaluation set has 50 questions: 45 that the docs cover (32 paraphrased, 13 exact) and 5 that they do not.

### 1. Retrieval

| Metric | Score | Meaning |
|---|---|---|
| hit@1 | 0.844 | The top result was correct |
| hit@3 | 1.000 | A correct result was in the top 3 |
| MRR | 0.915 | Average of 1 / rank of the first correct result |

Measured on the 45 covered questions. Run it with `--rag.eval.enabled=true` (off by default).

### 2. Answer quality (LLM judge)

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

There is no always-on public site. The app uses a free Cohere trial key, and Cohere does not allow trial keys for production use. So the demo is **available on request**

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
# Spring Boot Docs Assistant

**Ask a question about Spring Boot and get an answer grounded in the official documentation, with links to the exact sections it came from.**

A retrieval-augmented generation (RAG) application built end to end in **Java 21, Spring Boot 4, PostgreSQL/pgvector and React**: from parsing the raw documentation source to a web UI with cited answers.

![Screenshot of the Spring Boot Docs Assistant](rag/docs/screenshot.png)

---

## Why this project

General-purpose AI assistants often answer Spring Boot questions with outdated or mixed-version advice: a property from 2.x in a 4.x project, or configuration that was renamed long ago. This assistant answers **only** from one pinned version of the official docs (4.1.3), **cites its sources**, and says so when the docs don't cover a question instead of guessing.

## What it does

- **Grounded answers:** the LLM may use only the retrieved documentation excerpts, never its general knowledge.
- **Citations:** every claim is marked `[1]`, `[2]`, linking to the exact section on docs.spring.io.
- **Honest "I don't know":** out-of-scope or made-up questions (e.g. a non-existent property) get a refusal, not an invented answer.
- **Pluggable LLMs:** Cohere, Claude, or a local model via Ollama, switched with one configuration line.

## How it works

```mermaid
flowchart LR
    subgraph Ingestion["Ingestion (offline)"]
        A[117 AsciiDoc pages<br/>Spring Boot 4.1.3 source] --> B[Parse + clean<br/>AsciidoctorJ]
        B --> C[Section-aware<br/>chunking]
        C --> D[Cohere Embed 5<br/>1024-dim vectors]
        D --> E[(PostgreSQL<br/>+ pgvector)]
    end
    subgraph Query["Question time"]
        U[React UI] -->|question| API[Spring Boot API]
        API --> V[Embed question]
        V --> R[Nearest chunks<br/>HNSW index]
        R --> E
        R --> L[LLM answers from<br/>numbered sources only]
        L -->|answer + citations| U
    end
```

## Engineering highlights

- **Structure-aware ingestion, not PDF scraping.** The pipeline parses the documentation's AsciiDoc source into a section tree, resolves cross-references with a two-pass anchor index, and pulls in the real Java examples behind `include-code` directives (314 of 316 resolved). A self-check scans every chunk for leftover markup.
- **Chunking that respects the content.** Splits only between blocks, never inside a code sample; keeps notes and warnings with the paragraph they qualify; prefixes each chunk with its breadcrumb (`Spring Boot 4.1 > How-to > Data Access > …`) before embedding.
- **Incremental, failure-tolerant indexing.** Each chunk is fingerprinted (SHA-256); re-runs embed only what changed. Batches are saved as they complete and throttled to the provider's per-minute token limits, so an interrupted run resumes where it stopped.
- **Provider-independent generation.** One `LlmClient` interface, three implementations, a shared retry policy, and handling of provider quirks (reasoning "thinking" blocks, Ollama's silent context truncation).
- **Database schema as code.** Flyway migrations create the vector column, an HNSW index for semantic search, and a generated full-text column (ready for hybrid search).

## Tech stack

| Area | Technology |
|---|---|
| Backend | Java 21, Spring Boot 4.1 (Spring MVC, JdbcClient, RestClient), Flyway |
| Data | PostgreSQL 18 + pgvector (HNSW index), Docker Compose |
| AI | Cohere Embed 5 (embeddings), Cohere Command A+ / Claude / Ollama (answers) |
| Ingestion | AsciidoctorJ, custom cleaning and chunking pipeline |
| Frontend | React 19 + TypeScript, Vite, react-markdown |
| Testing | JUnit 5, AssertJ; 50-question retrieval evaluation set |

## By the numbers

| | |
|---|---|
| Documentation pages ingested | 117 (`reference` + `how-to` modules) |
| Sections / page intros extracted | 790 / 77 |
| Chunks embedded and stored | 984 |
| Code examples resolved from source | 314 of 316 |

## Roadmap

- [x] Ingestion pipeline: parse, clean, chunk
- [x] Embeddings + pgvector storage with incremental re-indexing
- [x] Grounded answers with citations; pluggable LLM providers
- [x] React UI
- [ ] Retrieval evaluation: baseline hit@k / MRR on 50 questions *(evaluation set ready)*
- [ ] Hybrid search (full-text + vector, Reciprocal Rank Fusion), measured against the baseline
- [ ] Streaming answers (Server-Sent Events)
- [ ] Deployment: single container, rate limiting, health checks

## Run it locally

```bash
docker compose up -d                       # PostgreSQL + pgvector
cp .env.example .env                       # add your COHERE_API_KEY
./mvnw spring-boot:run                     # API on :8080
cd frontend && npm install && npm run dev  # UI on :5173
```

First-time setup (cloning the docs source, running ingestion) and every configuration option are covered in **[the technical documentation](docs/TECHNICAL.md)**.

## Learn more

- **[docs/TECHNICAL.md](docs/TECHNICAL.md):** architecture, pipeline details, configuration, API, troubleshooting
- **[DEVLOG.md](DEVLOG.md):** decisions, problems encountered and how they were solved

## License

Source code: MIT. The Spring Boot documentation is © its authors under the Apache License 2.0 and is not redistributed in this repository.

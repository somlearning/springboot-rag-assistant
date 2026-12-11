# springdocs-rag

A retrieval-augmented generation (RAG) assistant that answers questions about **Spring Boot** using the official Spring Boot reference documentation, with **cited, clickable sources** for every answer.

Ask something like *"How do I configure a custom DataSource?"* and get a grounded answer that streams into a chat UI, with links that jump to the exact documentation section the answer came from. If the docs don't cover the question, the assistant says so instead of guessing.

> **Status:** 🚧 In active development. See the [Roadmap](#roadmap) for what is built and what is planned.

---

## Table of Contents

- [Why this project](#why-this-project)
- [Features](#features)
- [Architecture](#architecture)
- [Tech stack](#tech-stack)
- [Data source](#data-source)
- [How it works](#how-it-works)
- [Design decisions](#design-decisions)
- [Evaluation](#evaluation)
- [Getting started](#getting-started)
- [Configuration](#configuration)
- [Project structure](#project-structure)
- [Roadmap](#roadmap)
- [Future work](#future-work)
- [License](#license)

---

## Why this project

General-purpose LLMs often give outdated or version-mixed answers about fast-moving frameworks like Spring Boot: a 2.x property name in a 4.x project, or a configuration option that was renamed long ago. This project grounds every answer in one pinned version of the official docs, and it measures answer quality with an evaluation set instead of relying on "it looks right."

It is also a hands-on, end-to-end build of the core patterns behind production LLM features: ingestion and chunking, embeddings, hybrid retrieval, grounded generation, streaming APIs, and evaluation.

## Features

- **Grounded answers.** Answers are generated only from retrieved documentation chunks.
- **Citations.** Every answer links to the exact docs section (page plus anchor) it used.
- **Hybrid search.** Semantic (vector) search and lexical (full-text) search are combined with Reciprocal Rank Fusion, so exact terms like `spring.datasource.url` or `@ConditionalOnMissingBean` are found reliably.
- **Streaming responses.** Tokens stream to the UI over Server-Sent Events as they are generated.
- **"I don't know" behavior.** The assistant declines to answer when the retrieved context does not contain the answer.
- **Evaluation harness.** A gold question set measures retrieval hit rate and answer faithfulness, and is re-run after every change to chunking, retrieval, or prompts.

## Architecture

```mermaid
flowchart LR
    subgraph Ingestion["Ingestion (offline)"]
        A[Spring Boot docs<br/>AsciiDoc v4.1.3] --> B[Parser<br/>AsciidoctorJ]
        B --> C[Section-aware<br/>chunker]
        C --> D[Cohere<br/>embeddings]
        D --> E[(PostgreSQL<br/>+ pgvector)]
    end

    subgraph Query["Query (online)"]
        U[React chat UI] -->|question| API[Spring Boot API]
        API --> V[Embed query<br/>Cohere]
        V --> R[Hybrid retrieval<br/>vector + full-text + RRF]
        R --> E
        R --> G[Prompt builder<br/>context + citations]
        G --> L[Claude]
        L -->|SSE token stream| U
    end
```

## Tech stack

| Layer | Technology |
|---|---|
| Language / framework | Java 21, Spring Boot 4.1.x |
| Docs parsing | AsciidoctorJ |
| Embeddings | Cohere |
| Generation | Anthropic Claude |
| Vector + full-text store | PostgreSQL with pgvector; Postgres full-text search (`tsvector`) |
| API | Spring Web, Server-Sent Events for streaming |
| Frontend | React + TypeScript |
| Build | Maven |
| Containerization | Docker, Docker Compose |

## Data source

- **Corpus:** Spring Boot reference documentation, pinned to tag **`v4.1.3`** of [spring-projects/spring-boot](https://github.com/spring-projects/spring-boot).
- **Location in repo:** `documentation/spring-boot-docs/src/docs/antora/modules/`
- **Scope (MVP):** the `reference` and `how-to` modules. Javadoc/API pages are deliberately excluded, because their large volume of near-duplicate method listings tends to crowd out more useful results.
- **License:** the Spring Boot project is licensed under Apache License 2.0. This repository does not redistribute the documentation; it is cloned locally at ingestion time.

**Why a single pinned version?** Most sections barely change between minor releases. Ingesting several versions at once fills the index with near-duplicates and risks mixing incompatible guidance from different versions into one answer. Multi-version support is planned as a measured follow-up (see [Future work](#future-work)).

## How it works

### 1. Ingestion

1. Parse each `.adoc` file with AsciidoctorJ into a tree of sections.
2. Resolve or clean AsciiDoc-specific syntax (includes, attributes, cross-reference links) so the text makes sense to an LLM.
3. Split along section boundaries; split long sections further at paragraph breaks.
4. Prefix each chunk with its **breadcrumb path** before embedding, for example:
   `Spring Boot 4.1 > How-to > Data Access > Configure a Custom DataSource`
5. Embed the chunks with Cohere in batches and store them with their metadata in PostgreSQL.

### 2. Retrieval

1. Embed the user's question.
2. Run **vector search** (cosine similarity via pgvector) and **full-text search** (Postgres `tsvector`) in parallel.
3. Merge the two ranked lists with **Reciprocal Rank Fusion (RRF)** and keep the top *k* chunks.

### 3. Generation

1. Build a prompt containing the retrieved chunks, each tagged with a citation id.
2. Instruct Claude to answer only from the provided context, cite its sources, and say it doesn't know when the context is insufficient.
3. Stream the response to the client over SSE, followed by citation metadata.

## Design decisions

| Decision | Choice | Rationale |
|---|---|---|
| Chunking strategy | Section-aware, with a paragraph-level fallback | Docs already have meaningful boundaries; fixed-size splits break code blocks and tables apart. |
| Chunk size | ~300–500 tokens | Large enough for useful context, small enough for a precise embedding. |
| Overlap | Only when splitting a long section | Keeps ideas that span a split intact without adding near-duplicates everywhere. |
| Never split | Code blocks, tables | Half a code sample is worse than none. |
| Breadcrumb prefix | Prepended to each chunk before embedding | Gives context-free fragments ("set this to true") the context needed for accurate retrieval. |
| Hybrid search | Vector + full-text, fused with RRF | Embeddings handle paraphrases; lexical search handles exact identifiers. RRF merges rankings without needing to normalize scores across the two methods. |
| Version scope | Single pinned version for the MVP | Avoids near-duplicate chunks and answers that mix versions. |
| Packaging | Executable jar with embedded server | Self-contained and container-friendly. |

### Chunk metadata

| Field | Example | Purpose |
|---|---|---|
| `id` | `how-to/data-access#howto.data-access.configure-custom-datasource#0` | Stable identifier |
| `version` | `4.1.3` | Enables version filtering later |
| `module` | `how-to` | Scoping and filtering |
| `source_path` | `how-to/pages/data-access.adoc` | Traceability |
| `section_title` | `Configure a Custom DataSource` | Display |
| `breadcrumb` | `How-to > Data Access > Configure a Custom DataSource` | Embedding context + display |
| `anchor` | `howto.data-access.configure-custom-datasource` | Deep links |
| `url` | Public docs URL including `#anchor` | Clickable citation |
| `chunk_index` | `0` | Order within a section |
| `token_count` | `412` | Diagnostics and tuning |

## Evaluation

A RAG system is only as good as its measured quality. This project includes an evaluation harness built on a gold set of **30–50 hand-written questions** with known source sections.

| Metric | What it measures |
|---|---|
| **Retrieval hit rate @k** | Whether the correct section appears in the top *k* retrieved chunks |
| **MRR** (mean reciprocal rank) | How high the correct section ranks |
| **Faithfulness** | Whether the answer is supported by the retrieved context |
| **Correct refusal rate** | Whether out-of-scope questions get "I don't know" |

Results will be published here as the system is tuned. Each experiment (chunk size, hybrid vs. vector-only, breadcrumb prefix on/off) will be recorded with its before/after numbers.

| Experiment | Hit rate @5 | MRR | Faithfulness | Notes |
|---|---|---|---|---|
| *Baseline: vector-only* | — | — | — | Coming soon |
| *+ Hybrid search (RRF)* | — | — | — | Coming soon |
| *+ Breadcrumb prefix* | — | — | — | Coming soon |

## Getting started

### Prerequisites

- JDK 21
- Maven (or the included Maven wrapper `./mvnw`)
- Git
- Docker *(needed from Phase 2 onward, for PostgreSQL + pgvector)*
- Node.js *(needed from Phase 6 onward, for the React UI)*
- API keys for **Cohere** and **Anthropic** *(needed from Phase 2 onward)*

### 1. Clone this repository

```bash
git clone https://github.com/<your-username>/springdocs-rag.git
cd springdocs-rag
```

### 2. Clone the documentation source (outside this project)

```bash
git clone --depth 1 --branch v4.1.3 https://github.com/spring-projects/spring-boot.git ../spring-boot-src
```

### 3. Run the application

```bash
./mvnw spring-boot:run
```

The app starts on `http://localhost:8080`.

> Further steps (starting the database, running ingestion, launching the UI) will be added as each phase is completed.

## Configuration

Configuration lives in `src/main/resources/application.yml`. **Secrets are never committed**: API keys are read from environment variables, or from a local `.env` file that is listed in `.gitignore`.

| Environment variable | Description |
|---|---|
| `COHERE_API_KEY` | Cohere API key for embeddings |
| `ANTHROPIC_API_KEY` | Anthropic API key for Claude |
| `DOCS_SOURCE_PATH` | Path to the cloned docs `modules` directory |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | PostgreSQL connection |

Example `application.yml` (planned shape):

```yaml
rag:
  docs:
    source-path: ${DOCS_SOURCE_PATH}
    version: 4.1.3
    modules: [reference, how-to]
  chunking:
    max-tokens: 500
    overlap-tokens: 50
  retrieval:
    top-k: 5
```

## Project structure

*(Planned. It will evolve as the phases are built.)*

```
springdocs-rag/
├── src/main/java/.../springdocsrag/
│   ├── ingestion/     # AsciiDoc parsing, cleaning, chunking
│   ├── embedding/     # Cohere client, batching
│   ├── store/         # pgvector + full-text repository
│   ├── retrieval/     # Vector, lexical, RRF fusion
│   ├── generation/    # Prompt building, Claude client
│   └── api/           # REST + SSE endpoints
├── src/main/resources/
│   └── application.yml
├── eval/              # Gold question set + evaluation runner
├── frontend/          # React + TypeScript chat UI
├── docker-compose.yml
└── README.md
```

## Roadmap

- [x] **Phase 0 — Decisions:** stack, dataset, model providers
- [x] **Phase 1 — Ingestion and chunking:** parse AsciiDoc, section-aware chunks with metadata
- [ ] **Phase 2 — Embeddings and storage:** Postgres + pgvector in Docker, batch embedding
- [ ] **Phase 3 — Retrieval:** vector search → hybrid search with RRF
- [ ] **Phase 4 — Generation:** grounded prompts, citations, "I don't know" behavior
- [ ] **Phase 5 — API with streaming:** REST endpoint with SSE
- [ ] **Phase 6 — React chat UI:** streaming rendering, citation chips
- [ ] **Phase 7 — Evaluation:** gold set, hit rate, MRR, faithfulness
- [ ] **Phase 8 — Polish and ship:** Docker Compose, observability, prompt-injection guard, deployed demo

## Future work

- **Multi-version support** (3.x and later) with version-aware filtering, measured against the single-version baseline
- **Re-ranking** of retrieved chunks with a cross-encoder model
- **Conversation memory** for follow-up questions
- **Incremental re-ingestion** when the docs change
- **Observability:** token usage, latency, and cost per query

## License

This project's source code is released under the MIT License. 

The Spring Boot documentation is © its authors and licensed under the Apache License 2.0. It is not redistributed in this repository.
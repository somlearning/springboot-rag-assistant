# Setup guide

## You need
- JDK 21
- Git
- Docker Desktop
- A Cohere API key (needed for embeddings, whichever LLM you choose)

## 1. Get the Spring Boot docs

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

## 2. Create `.env` in the project root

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

## 3. Start the database

```bash
docker compose up -d
```

PostgreSQL 18 with pgvector 0.8.6 on port `5433`. Compose reads `DB_PASSWORD` from `.env` and stops if it is missing. Flyway creates the tables when the app starts.

## 4. Build

```bash
./mvnw clean package
```

Maven also builds the React UI (folder `ragUI`) into the jar.

## 5. Load the docs (first time only)

Start the app **from the project root** (that is where `.env` is read) with ingestion turned on:

```bash
java -jar target/*.jar --rag.ingestion.enabled=true
```

It parses the docs, splits them into chunks, embeds them with Cohere and stores them. This uses part of your Cohere quota, so run it once. Stop the app with Ctrl+C when it finishes.

Check the result: list the tables, then count the rows in the chunks table. Expect **1029**.

```bash
docker compose exec postgres psql -U rag -d springdocs_rag -c "\dt"
```

## 6. Run

```bash
java -jar target/*.jar
```

- UI: http://localhost:8080
- Health: http://localhost:8080/actuator/health (shows only UP or DOWN)

## Running from IntelliJ

Open **Run → Edit Configurations** and set **Working directory** to the project root. Then `.env` is found without any environment variables.

## Troubleshooting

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

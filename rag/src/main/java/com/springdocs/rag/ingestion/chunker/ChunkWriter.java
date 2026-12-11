package com.springdocs.rag.ingestion.chunker;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Writes chunks as JSON Lines: one JSON object per line.
 * Easy to inspect (open it, grep it), easy to stream into the database in Phase 2.
 *
 * Note: Spring Boot 4 uses Jackson 3, whose package is "tools.jackson" (Jackson 2 was "com.fasterxml.jackson").
 * The JsonMapper bean is auto-configured by Spring Boot.
 */
@Component
public class ChunkWriter {

    private final JsonMapper jsonMapper;
    private final Path output;

    public ChunkWriter(JsonMapper jsonMapper, @Value("${rag.chunking.output:data/chunks.jsonl}") String output) {
        this.jsonMapper = jsonMapper;
        this.output = Path.of(output).toAbsolutePath().normalize();
    }

    public Path write(List<Chunk> chunks) throws IOException {
        Files.createDirectories(output.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            for (Chunk chunk : chunks) {
                writer.write(jsonMapper.writeValueAsString(chunk));   // newlines inside text are escaped as \n
                writer.newLine();
            }
        }
        return output;
    }
}

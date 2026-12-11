package com.springdocs.rag.embedding;

import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Task 7 smoke test: embed 3 doc-like texts and 1 question, and print how similar they are.
 * Runs only when rag.demo.embedding=true, so it never costs money by accident.
 */
@Component
@ConditionalOnProperty(name = "rag.demo.embedding", havingValue = "true")
public class EmbeddingDemoRunner implements CommandLineRunner {

    private final CohereEmbeddingClient client;

    public EmbeddingDemoRunner(CohereEmbeddingClient client) {
        this.client = client;
    }

    @Override
    public void run(String... args) {
        List<String> documents = List.of(
                "Spring Boot 4.1 > How-to > Data Access > Configure a Custom DataSource\n\n"
                        + "To configure your own DataSource, define a @Bean of that type in your configuration.",
                "Spring Boot 4.1 > Reference > Actuator > Endpoints\n\n"
                        + "Actuator endpoints let you monitor and interact with your application over HTTP or JMX.",
                "Spring Boot 4.1 > How-to > Data Access > Configure JPA Properties\n\n"
                        + "Spring Data JPA properties can be set with the spring.jpa.properties.* prefix.");
        String question = "How do I set up my own database connection pool?";

        List<float[]> docVectors = client.embedDocuments(documents);
        float[] questionVector = client.embedQuery(question);

        System.out.println("\nQuestion: " + question + "   (vector dimension: " + questionVector.length + ")");
        for (int i = 0; i < documents.size(); i++) {
            String title = documents.get(i).lines().findFirst().orElse("");
            System.out.printf("  %.3f  %s%n", VectorMath.cosine(questionVector, docVectors.get(i)), title);
        }
        System.out.println();
    }
}

package com.springdocs.rag.retrieval;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Task 9: try retrieval from the browser.
 *   GET http://localhost:8080/api/search?q=how do I configure a custom datasource&k=5
 * Returns the k nearest chunks as JSON (Spring converts the records automatically).
 */
@RestController
@RequestMapping("/api")
public class SearchController {

    private final VectorSearchService searchService;

    public SearchController(VectorSearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping("/search")
    public List<SearchResult> search(@RequestParam("q") String question,
                                     @RequestParam(name = "k", defaultValue = "5") int topK) {
        if (question.isBlank()) {
            throw new IllegalArgumentException("q must not be empty");
        }
        return searchService.search(question.strip(), Math.clamp(topK, 1, 20));   // Math.clamp: Java 21
    }
}

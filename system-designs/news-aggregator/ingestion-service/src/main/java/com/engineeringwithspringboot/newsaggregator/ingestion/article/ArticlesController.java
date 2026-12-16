package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What this service holds for a publisher, with when and how each article was found. Internal. */
@RestController
class ArticlesController {

    private final Articles articles;

    ArticlesController(Articles articles) {
        this.articles = articles;
    }

    @GetMapping("/internal/articles")
    List<Articles.Stored> byPublisher(@RequestParam String publisher) {
        return articles.byPublisher(publisher);
    }
}

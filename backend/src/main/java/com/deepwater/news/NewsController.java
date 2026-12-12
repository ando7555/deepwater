package com.deepwater.news;

import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Latest AI news for software engineering, for every signed-in member (the Home page). Read-only. */
@RestController
@RequestMapping("/api/v1/news")
public class NewsController {
    private final NewsService news;

    public NewsController(NewsService news) {
        this.news = news;
    }

    /** {@code topic}: CODING, AGENTS, MODELS, INFRA, SECURITY or GENERAL. {@code product}: ECHO, HARBOR, ... */
    @GetMapping
    Feed latest(
            @RequestParam(required = false) String topic,
            @RequestParam(required = false) String product,
            @RequestParam(defaultValue = "30") int limit) {
        List<Item> items = news.latest(topic, product, limit).stream()
                .map(i -> new Item(
                        i.id(), i.source(), i.title(), i.url(), i.summary(), i.topic(), i.products(), i.publishedAt()))
                .toList();
        return new Feed(items, topicList(), news.lastRefresh());
    }

    private static List<String> topicList() {
        var out = new java.util.ArrayList<>(NewsFeeds.TOPICS.keySet());
        out.add("GENERAL");
        return out;
    }

    record Item(
            String id,
            String source,
            String title,
            String url,
            String summary,
            String topic,
            List<String> products,
            Instant publishedAt) {}

    record Feed(List<Item> items, List<String> topics, Instant lastRefresh) {}
}

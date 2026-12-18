package com.deepwater.news;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Deepwater's AI news knowledge base: the latest AI news for software engineering, read from free public RSS/Atom
 * feeds every few hours, sorted by topic (coding, agents, models, infra, security) and by the Deepwater products it
 * touches. Members read it on the Home page; the owner's AI workspace recombines it into proposals for changing
 * direction. Items are kept for {@value #KEEP_DAYS} days.
 */
@Service
public class NewsService {
    private static final Logger log = LoggerFactory.getLogger(NewsService.class);
    public static final int KEEP_DAYS = 30;
    private static final int MAX_LIST = 150;
    private static final int MAX_FEED_BYTES = 3 * 1024 * 1024;
    private static final Duration MIN_GAP = Duration.ofMinutes(10);
    public static final Set<String> PRODUCTS =
            Set.of("ECHO", "AMBER", "HARBOR", "ASK_DEEPWATER", "AI_FASHION", "PLATFORM");

    /** One news item. {@code usedAt}: when the AI workspace last recombined it into ideas. */
    public record NewsItem(
            String id,
            String source,
            String title,
            String url,
            String summary,
            String topic,
            List<String> products,
            Instant publishedAt,
            Instant usedAt) {}

    /** How each feed did on its last read. */
    public record SourceStatus(String name, String url, int items, Instant checkedAt, String error) {}

    private final JdbcTemplate db;
    private final boolean enabled;
    private final List<NewsFeeds.Feed> feeds;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final AtomicBoolean running = new AtomicBoolean();
    private final Map<String, SourceStatus> statuses = new ConcurrentHashMap<>();
    private volatile Instant lastRefresh;
    private ScheduledExecutorService scheduler;

    public NewsService(
            JdbcTemplate db,
            @Value("${deepwater.news.enabled:true}") boolean enabled,
            @Value("${deepwater.news.feeds:}") String feeds) {
        this.db = db;
        this.enabled = enabled;
        this.feeds = Arrays.stream(feeds == null ? new String[0] : feeds.split(","))
                .map(NewsFeeds.Feed::parse)
                .filter(Objects::nonNull)
                .toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    void schedule() {
        if (!enabled || feeds.isEmpty()) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("ai-news").factory());
        scheduler.scheduleWithFixedDelay(this::refreshAll, 90, 3L * 60 * 60, TimeUnit.SECONDS);
    }

    public boolean enabled() {
        return enabled && !feeds.isEmpty();
    }

    public boolean refreshing() {
        return running.get();
    }

    public Instant lastRefresh() {
        return lastRefresh;
    }

    public List<SourceStatus> sources() {
        return feeds.stream()
                .map(f -> statuses.getOrDefault(f.url(), new SourceStatus(f.name(), f.url(), 0, null, null)))
                .toList();
    }

    // ---------------------------------------------------------------- reading

    /** The newest items, optionally only one topic and/or one product. */
    public List<NewsItem> latest(String topic, String product, int limit) {
        String t = upper(topic);
        String p = upper(product);
        if (t != null && !NewsFeeds.TOPICS.containsKey(t) && !"GENERAL".equals(t))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown topic: " + topic + ".");
        if (p != null && !PRODUCTS.contains(p))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown product: " + product + ".");
        List<String> where = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (t != null) {
            where.add("topic=?");
            args.add(t);
        }
        if (p != null) {
            where.add("products like ?");
            args.add("%" + p + "%");
        }
        String sql = "select * from ai_news" + (where.isEmpty() ? "" : " where " + String.join(" and ", where))
                + " order by published_at desc limit " + Math.clamp(limit, 1, MAX_LIST);
        return db.query(sql, this::row, args.toArray());
    }

    /** Items by id, in the order asked, unknown ids skipped. */
    public List<NewsItem> byIds(List<String> ids) {
        List<NewsItem> out = new ArrayList<>();
        for (String id : ids) out.addAll(db.query("select * from ai_news where id=?", this::row, id));
        return out;
    }

    /** Fresh items (last {@code days} days) not recombined yet, newest first. */
    public List<NewsItem> unused(int days) {
        return db.query(
                "select * from ai_news where used_at is null and published_at > ? order by published_at desc limit "
                        + MAX_LIST,
                this::row,
                Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS)));
    }

    public void markUsed(List<String> ids) {
        Timestamp now = Timestamp.from(Instant.now());
        for (String id : ids) db.update("update ai_news set used_at=? where id=? and used_at is null", now, id);
    }

    private NewsItem row(ResultSet rs, int n) throws SQLException {
        Timestamp used = rs.getTimestamp("used_at");
        return new NewsItem(
                rs.getString("id"),
                rs.getString("source"),
                rs.getString("title"),
                rs.getString("url"),
                rs.getString("summary"),
                rs.getString("topic"),
                List.of(rs.getString("products").split(",")),
                rs.getTimestamp("published_at").toInstant(),
                used == null ? null : used.toInstant());
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.strip().toUpperCase();
    }

    // ---------------------------------------------------------------- fetching

    /** Starts a refresh in the background unless one is running or the last one was a moment ago. */
    public String requestRefresh() {
        if (!enabled()) return "News feeds are turned off on this server.";
        if (running.get()) return "Already reading the news feeds.";
        if (lastRefresh != null && lastRefresh.plus(MIN_GAP).isAfter(Instant.now()))
            return "The news was refreshed less than ten minutes ago.";
        Thread.ofVirtual().name("ai-news-now").start(this::refreshAll);
        return "Reading the news feeds now. This takes up to a minute.";
    }

    void refreshAll() {
        if (!running.compareAndSet(false, true)) return;
        try {
            for (NewsFeeds.Feed feed : feeds) {
                try {
                    List<NewsFeeds.Item> items = NewsFeeds.parse(feed.name(), get(feed.url()));
                    int added = store(items);
                    statuses.put(
                            feed.url(), new SourceStatus(feed.name(), feed.url(), items.size(), Instant.now(), null));
                    log.info("AI news: {} gave {} items, {} new", feed.name(), items.size(), added);
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException | RuntimeException ex) {
                    log.warn("AI news: could not read {}: {}", feed.name(), ex.toString());
                    statuses.put(
                            feed.url(),
                            new SourceStatus(
                                    feed.name(),
                                    feed.url(),
                                    0,
                                    Instant.now(),
                                    "The feed did not answer or was not RSS/Atom."));
                }
            }
            db.update(
                    "delete from ai_news where published_at < ?",
                    Timestamp.from(Instant.now().minus(KEEP_DAYS, ChronoUnit.DAYS)));
            lastRefresh = Instant.now();
        } finally {
            running.set(false);
        }
    }

    private String get(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "DeepwaterNews/1.0 (feed reader)")
                .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml")
                .GET()
                .build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = response.body()) {
            if (response.statusCode() / 100 != 2) throw new IOException("HTTP " + response.statusCode());
            return new String(body.readNBytes(MAX_FEED_BYTES), StandardCharsets.UTF_8);
        }
    }

    /** Saves items not seen before (same URL or same title); returns how many were new. */
    int store(List<NewsFeeds.Item> items) {
        int added = 0;
        Instant now = Instant.now();
        Instant oldest = now.minus(KEEP_DAYS, ChronoUnit.DAYS);
        for (NewsFeeds.Item item : items) {
            if (item.publishedAt().isBefore(oldest)) continue;
            Integer seen = db.queryForObject(
                    "select count(*) from ai_news where url=? or title=?", Integer.class, item.url(), item.title());
            if (seen != null && seen > 0) continue;
            try {
                db.update(
                        "insert into ai_news(id,source,title,url,summary,topic,products,published_at,fetched_at) values (?,?,?,?,?,?,?,?,?)",
                        UUID.randomUUID().toString(),
                        item.source(),
                        item.title(),
                        item.url(),
                        item.summary(),
                        item.topic(),
                        String.join(",", item.products()),
                        Timestamp.from(item.publishedAt().isAfter(now) ? now : item.publishedAt()),
                        Timestamp.from(now));
                added++;
            } catch (DuplicateKeyException _) {
                // another refresh saved it a moment ago
            }
        }
        return added;
    }
}

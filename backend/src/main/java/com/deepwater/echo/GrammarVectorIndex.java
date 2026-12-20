package com.deepwater.echo;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Vectors of every grammar point, kept in echo_grammar_vectors and searched in memory (ADR-0003 §6). A point is
 * embedded again only when its text or the model changed. Indexing runs in the background after start-up and never
 * blocks a request; until it is done, searches use the keyword match.
 */
@Service
public class GrammarVectorIndex {
    private static final Logger log = LoggerFactory.getLogger(GrammarVectorIndex.class);

    private final GrammarMap map;
    private final TextEmbedder embedder;
    private final JdbcTemplate db;
    private volatile Map<String, List<Entry>> byLanguage = Map.of();

    public GrammarVectorIndex(GrammarMap map, TextEmbedder embedder, JdbcTemplate db) {
        this.map = map;
        this.embedder = embedder;
        this.db = db;
    }

    @EventListener(ApplicationReadyEvent.class)
    void startInBackground() {
        if (embedder.available()) Thread.ofVirtual().name("grammar-vectors").start(this::refresh);
    }

    /** Embeds the points whose text or model changed and loads every vector. Returns how many were embedded. */
    public synchronized int refresh() {
        int embedded = 0;
        try {
            for (String language : map.languages()) embedded += refresh(language);
        } catch (RuntimeException ex) {
            log.warn("Grammar vectors not refreshed, keyword search stays on: {}", ex.getMessage());
        }
        load();
        return embedded;
    }

    private int refresh(String language) {
        Map<String, String[]> stored = new HashMap<>();
        db.query(
                "select point_id,text_hash,model from echo_grammar_vectors where language_code=?",
                rs -> {
                    stored.put(rs.getString(1), new String[] {rs.getString(2), rs.getString(3)});
                },
                language);
        List<GrammarMap.Point> stale = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (GrammarMap.Point point : map.points(language)) {
            String text = textOf(point);
            String[] row = stored.get(point.id());
            if (row == null || !row[0].equals(hash(text)) || !row[1].equals(embedder.model())) {
                stale.add(point);
                texts.add(text);
            }
        }
        if (stale.isEmpty()) return 0;
        List<float[]> vectors = embedder.embed(texts);
        for (int i = 0; i < stale.size(); i++) {
            GrammarMap.Point point = stale.get(i);
            db.update("delete from echo_grammar_vectors where point_id=?", point.id());
            db.update(
                    "insert into echo_grammar_vectors(point_id,language_code,text_hash,model,dimension,vector) values(?,?,?,?,?,?)",
                    point.id(),
                    language,
                    hash(texts.get(i)),
                    embedder.model(),
                    vectors.get(i).length,
                    encode(vectors.get(i)));
        }
        return stale.size();
    }

    private void load() {
        Map<String, List<Entry>> loaded = new HashMap<>();
        db.query(
                "select point_id,language_code,vector from echo_grammar_vectors where model=?",
                rs -> {
                    if (map.point(rs.getString(1)).isPresent())
                        loaded.computeIfAbsent(rs.getString(2), _ -> new ArrayList<>())
                                .add(new Entry(rs.getString(1), normalize(decode(rs.getString(3)))));
                },
                embedder.model());
        byLanguage = loaded;
    }

    /** True once every point of the language has a vector from the current model. */
    public boolean ready(String language) {
        return embedder.available()
                && byLanguage.getOrDefault(language, List.of()).size()
                        == map.points(language).size()
                && !map.points(language).isEmpty();
    }

    /** The closest points by cosine similarity, best first. */
    public List<Scored> nearest(String language, float[] query, int limit) {
        float[] q = normalize(query);
        return byLanguage.getOrDefault(language, List.of()).stream()
                .filter(entry -> entry.vector().length == q.length)
                .map(entry -> new Scored(entry.pointId(), dot(entry.vector(), q)))
                .sorted(Comparator.comparingDouble(Scored::similarity).reversed())
                .limit(limit)
                .toList();
    }

    /** What is embedded for a point: its name, rule, examples and typical mistakes. */
    static String textOf(GrammarMap.Point point) {
        return point.name() + ". " + point.rule() + " Examples: " + String.join("; ", point.examples())
                + ". Typical mistakes: " + String.join("; ", point.mistakes());
    }

    static String hash(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String encode(float[] vector) {
        ByteBuffer bytes = ByteBuffer.allocate(vector.length * Float.BYTES);
        for (float value : vector) bytes.putFloat(value);
        return Base64.getEncoder().encodeToString(bytes.array());
    }

    static float[] decode(String text) {
        ByteBuffer bytes = ByteBuffer.wrap(Base64.getDecoder().decode(text));
        float[] vector = new float[bytes.remaining() / Float.BYTES];
        for (int i = 0; i < vector.length; i++) vector[i] = bytes.getFloat();
        return vector;
    }

    static float[] normalize(float[] vector) {
        double length = 0;
        for (float value : vector) length += value * value;
        length = Math.sqrt(length);
        float[] unit = new float[vector.length];
        if (length == 0) return unit;
        for (int i = 0; i < vector.length; i++) unit[i] = (float) (vector[i] / length);
        return unit;
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += a[i] * b[i];
        return sum;
    }

    /** One stored vector. A class, not a record: records compare arrays by reference. */
    static final class Entry {
        private final String pointId;
        private final float[] vector;

        Entry(String pointId, float[] vector) {
            this.pointId = pointId;
            this.vector = vector;
        }

        String pointId() {
            return pointId;
        }

        float[] vector() {
            return vector;
        }
    }

    public record Scored(String pointId, double similarity) {}
}

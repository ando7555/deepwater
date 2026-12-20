package com.deepwater.platform.story;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * "Your story": one story a person tells, read once into {@link StorySignals}, then shared with each product only
 * if the person switches that product on. Every change publishes {@link StoryShared}; products listen and keep their
 * own copy of the signals. Nothing here calls a product.
 */
@Service
public class StoryService {
    public static final int MIN_TEXT = 20;
    public static final int MAX_TEXT = 2000;
    public static final int MAX_STORIES = 20;
    /** The Story pulse never shows a group smaller than this. */
    public static final int MIN_GROUP = 5;

    private static final Logger log = LoggerFactory.getLogger(StoryService.class);
    private static final String COLUMNS =
            "id,text,source_language,created_at,share_with_amber,share_with_harbor,share_with_savour,signals,signals_source";
    private static final String AI = "AI";
    private static final String RULES = "RULES";

    private final JdbcTemplate db;
    private final StoryReader ai;
    private final RuleStoryReader rules = new RuleStoryReader();
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;

    public StoryService(JdbcTemplate db, StoryReader ai, ApplicationEventPublisher events, ObjectMapper json) {
        this.db = db;
        this.ai = ai;
        this.events = events;
        this.json = json;
    }

    /** What the person writes. {@code useAi} asks for the hosted model; consents may be null (all off). */
    public record StoryInput(String text, String sourceLanguage, Boolean useAi, StoryConsents consents) {}

    /** Whether a hosted model can read stories, and which company would receive the text. */
    public record ReaderStatus(boolean aiAvailable, String sharesWith) {}

    public record Count(String value, int people) {}

    /** Anonymous counts for the owner: no text, no account ids, no group under {@code minGroup} people. */
    public record Pulse(List<Count> lifeEvents, List<Count> professions, int minGroup) {}

    public ReaderStatus reader() {
        return new ReaderStatus(ai.available(), ai.sharesWith());
    }

    @Transactional
    public Story create(String accountId, StoryInput input) {
        String text = input.text() == null ? "" : input.text().strip();
        if (text.length() < MIN_TEXT || text.length() > MAX_TEXT)
            throw bad("Write your story in " + MIN_TEXT + "–" + MAX_TEXT + " characters.");
        String language = language(input.sourceLanguage());
        Integer count = db.queryForObject("select count(*) from story where account_id=?", Integer.class, accountId);
        if (count != null && count >= MAX_STORIES)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "You can keep " + MAX_STORIES + " stories. Delete one to tell a new one.");
        StorySignals signals = null;
        String readBy = RULES;
        if (Boolean.TRUE.equals(input.useAi()) && ai.available()) {
            try {
                StorySignals read = ai.read(text, language);
                signals = StorySignals.clean(
                        read.traits(),
                        read.profession(),
                        read.lifeEvent(),
                        read.occasion(),
                        read.styleWords(),
                        read.skills());
                readBy = AI;
            } catch (RuntimeException failed) {
                log.warn("Story reader failed, using rules: {}", failed.toString());
            }
        }
        if (signals == null) signals = rules.read(text, language);
        StoryConsents consents = input.consents() == null ? StoryConsents.NONE : input.consents();
        String id = UUID.randomUUID().toString();
        db.update(
                "insert into story(id,account_id,text,source_language,created_at,share_with_amber,share_with_harbor,"
                        + "share_with_savour,signals,signals_source,life_event,profession) values(?,?,?,?,?,?,?,?,?,?,?,?)",
                id,
                accountId,
                text,
                language,
                Timestamp.from(Instant.now()),
                consents.amber(),
                consents.harbor(),
                consents.savour(),
                json.writeValueAsString(signals),
                readBy,
                signals.lifeEvent(),
                signals.profession());
        Story story = story(accountId, id);
        publish(accountId, story);
        return story;
    }

    public List<Story> mine(String accountId) {
        return db.query(
                "select " + COLUMNS + " from story where account_id=? order by created_at desc, id",
                (rs, row) -> new Story(
                        rs.getString("id"),
                        rs.getString("text"),
                        rs.getString("source_language"),
                        rs.getTimestamp("created_at").toInstant(),
                        new StoryConsents(
                                rs.getBoolean("share_with_amber"),
                                rs.getBoolean("share_with_harbor"),
                                rs.getBoolean("share_with_savour")),
                        signals(rs.getString("signals")),
                        rs.getString("signals_source")),
                accountId);
    }

    /** One of the person's own stories; another person's story is "not found". */
    public Story story(String accountId, String storyId) {
        return mine(accountId).stream()
                .filter(s -> s.id().equals(storyId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found."));
    }

    @Transactional
    public Story updateConsent(String accountId, String storyId, StoryConsents consents) {
        if (consents == null) throw bad("Say which products may use this story.");
        story(accountId, storyId);
        db.update(
                "update story set share_with_amber=?,share_with_harbor=?,share_with_savour=? where id=? and account_id=?",
                consents.amber(),
                consents.harbor(),
                consents.savour(),
                storyId,
                accountId);
        Story story = story(accountId, storyId);
        publish(accountId, story);
        return story;
    }

    @Transactional
    public void delete(String accountId, String storyId) {
        story(accountId, storyId);
        db.update("delete from story where id=? and account_id=?", storyId, accountId);
        // Every product forgets what it kept from this story.
        events.publishEvent(new StoryShared(accountId, storyId, StorySignals.NONE, StoryConsents.NONE, null));
    }

    /**
     * Counts of life events and professions over everyone's stories, counted in people (one person with three
     * stories counts once). Groups of fewer than {@code minGroup} people are left out, and so is any text.
     */
    public Pulse pulse(int minGroup) {
        int min = Math.max(minGroup, MIN_GROUP);
        return new Pulse(counts("life_event", min), counts("profession", min), min);
    }

    private List<Count> counts(String column, int min) {
        return db.query(
                "select " + column + " as v, count(distinct account_id) as people from story where " + column
                        + " is not null group by " + column
                        + " having count(distinct account_id) >= ? order by people desc, v",
                (rs, row) -> new Count(rs.getString("v"), rs.getInt("people")),
                min);
    }

    private void publish(String accountId, Story story) {
        events.publishEvent(new StoryShared(accountId, story.id(), story.signals(), story.consents(), story.text()));
    }

    private StorySignals signals(String stored) {
        if (stored == null || stored.isBlank()) return StorySignals.NONE;
        StorySignals raw = json.readValue(stored, StorySignals.class);
        return StorySignals.clean(
                raw.traits(), raw.profession(), raw.lifeEvent(), raw.occasion(), raw.styleWords(), raw.skills());
    }

    private static String language(String code) {
        if (code == null || code.isBlank()) return "en";
        String clean = code.strip().toLowerCase(java.util.Locale.ROOT);
        if (!clean.matches("[a-z]{2,3}")) throw bad("Choose the language your story is written in.");
        return clean;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}

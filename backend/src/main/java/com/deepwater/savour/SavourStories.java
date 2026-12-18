package com.deepwater.savour;

import com.deepwater.platform.story.StoryProduct;
import com.deepwater.platform.story.StoryShared;
import com.deepwater.platform.story.StorySignals;
import com.deepwater.savour.Savour.Look;
import com.deepwater.savour.Savour.LookRequest;
import com.deepwater.savour.Savour.Mood;
import com.deepwater.savour.Savour.Occasion;
import com.deepwater.savour.Savour.Weather;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Savour's part of "Your story": while the person shares a story with Savour, the occasion and style words in it
 * become one suggested look ("For your graduation day"), built by the same rules stylist from the clothes they own.
 */
@Service
public class SavourStories {
    private final JdbcTemplate db;
    private final SavourService savour;

    public SavourStories(JdbcTemplate db, SavourService savour) {
        this.db = db;
        this.savour = savour;
    }

    /** One look for the occasion in the story; {@code label} says which occasion, e.g. "graduation day". */
    public record StoryLook(String storyId, String label, Occasion occasion, Mood mood, Look look) {}

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onStoryShared(StoryShared event) {
        var signals = event.signalsFor(StoryProduct.SAVOUR);
        if (signals.isEmpty()
                || (signals.get().occasion() == null
                        && signals.get().styleWords().isEmpty())) {
            db.update("delete from savour_story_hints where story_id=?", event.storyId());
            return;
        }
        StorySignals s = signals.get();
        String words = String.join(",", s.styleWords());
        if (db.update(
                        "update savour_story_hints set occasion=?,style_words=?,updated_at=current_timestamp where story_id=?",
                        s.occasion(),
                        words,
                        event.storyId())
                == 0)
            db.update(
                    "insert into savour_story_hints(story_id,account_id,occasion,style_words) values(?,?,?,?)",
                    event.storyId(),
                    event.accountId(),
                    s.occasion(),
                    words);
    }

    /** One look from the newest story shared with Savour, or null when there is none. */
    public StoryLook look(String accountId) {
        record Hint(String storyId, String occasion, List<String> words) {}
        Hint hint = db
                .query(
                        "select story_id,occasion,style_words from savour_story_hints where account_id=? order by updated_at desc limit 1",
                        (rs, row) -> new Hint(
                                rs.getString("story_id"), rs.getString("occasion"), split(rs.getString("style_words"))),
                        accountId)
                .stream()
                .findFirst()
                .orElse(null);
        if (hint == null) return null;
        Occasion occasion = occasion(hint.occasion());
        Mood mood = mood(hint.occasion(), hint.words());
        String label = label(hint.occasion());
        var result = savour.looks(accountId, new LookRequest(occasion, Weather.MILD, mood, null, false));
        if (result.looks().isEmpty()) return null;
        Look first = result.looks().getFirst();
        Look titled =
                new Look(first.key(), "For your " + label, first.pieces(), first.why(), first.tip(), first.source());
        return new StoryLook(hint.storyId(), label, occasion, mood, titled);
    }

    static Occasion occasion(String storyOccasion) {
        return switch (storyOccasion == null ? "" : storyOccasion) {
            case "GRADUATION", "WEDDING", "PARTY" -> Occasion.PARTY;
            case "JOB_INTERVIEW" -> Occasion.INTERVIEW;
            case "FIRST_DATE" -> Occasion.DATE;
            case "TRAVEL" -> Occasion.TRAVEL;
            case "WORK" -> Occasion.WORK;
            default -> Occasion.CASUAL;
        };
    }

    /** Style words win; without them the occasion sets the mood. */
    static Mood mood(String storyOccasion, List<String> words) {
        for (String word : words) {
            switch (word) {
                case "elegant", "classy", "chic" -> {
                    return Mood.ELEGANT;
                }
                case "bold", "playful", "fun", "colourful", "colorful", "bright" -> {
                    return Mood.PLAYFUL;
                }
                case "confident", "proud", "sharp" -> {
                    return Mood.CONFIDENT;
                }
                case "calm", "relaxed", "simple", "cosy", "cozy", "minimal" -> {
                    return Mood.CALM;
                }
                default -> {
                    // not a mood word; try the next
                }
            }
        }
        return switch (storyOccasion == null ? "" : storyOccasion) {
            case "GRADUATION", "WEDDING" -> Mood.ELEGANT;
            case "JOB_INTERVIEW", "WORK" -> Mood.CONFIDENT;
            case "PARTY", "FIRST_DATE" -> Mood.PLAYFUL;
            default -> Mood.CALM;
        };
    }

    static String label(String storyOccasion) {
        return switch (storyOccasion == null ? "" : storyOccasion) {
            case "GRADUATION" -> "graduation day";
            case "WEDDING" -> "the wedding";
            case "JOB_INTERVIEW" -> "job interview";
            case "FIRST_DATE" -> "first date";
            case "PARTY" -> "party";
            case "TRAVEL" -> "trip";
            case "WORK" -> "work day";
            default -> "everyday";
        };
    }

    private static List<String> split(String value) {
        return value == null || value.isBlank()
                ? List.of()
                : Arrays.stream(value.split(","))
                        .map(String::strip)
                        .filter(v -> !v.isEmpty())
                        .toList();
    }
}

package com.deepwater.amber;

import com.deepwater.platform.story.StoryProduct;
import com.deepwater.platform.story.StoryShared;
import com.deepwater.platform.story.StorySignals;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * What Amber keeps from a person's story: traits, the life event and the first lines, and only while the person
 * shares that story with Amber. Used for "You both value ambition" reasons and a short story card. Nothing here is
 * ever sent to a model: the signals were computed from the person's own story before Amber saw them.
 */
@Service
public class AmberStories {
    private final JdbcTemplate db;

    public AmberStories(JdbcTemplate db) {
        this.db = db;
    }

    /** The story card on a profile: what the person shares, from their newest shared story. */
    public record StoryCard(List<String> traits, String lifeEvent, String excerpt) {}

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onStoryShared(StoryShared event) {
        var signals = event.signalsFor(StoryProduct.AMBER);
        if (signals.isEmpty()) {
            db.update("delete from amber_story_signals where story_id=?", event.storyId());
            return;
        }
        StorySignals s = signals.get();
        String excerpt = event.excerptForAmber().orElse(null);
        if (db.update(
                        "update amber_story_signals set traits=?,life_event=?,excerpt=?,updated_at=current_timestamp where story_id=?",
                        String.join(",", s.traits()),
                        s.lifeEvent(),
                        excerpt,
                        event.storyId())
                == 0)
            db.update(
                    "insert into amber_story_signals(story_id,account_id,traits,life_event,excerpt) values(?,?,?,?,?)",
                    event.storyId(),
                    event.accountId(),
                    String.join(",", s.traits()),
                    s.lifeEvent(),
                    excerpt);
    }

    /** The newest story the person shares with Amber, or null. */
    public StoryCard card(String accountId) {
        return db
                .query(
                        "select traits,life_event,excerpt from amber_story_signals where account_id=? order by updated_at desc limit 1",
                        (rs, row) -> new StoryCard(
                                split(rs.getString("traits")),
                                StorySignals.label(rs.getString("life_event")),
                                rs.getString("excerpt")),
                        accountId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    /** All traits across the stories a person shares with Amber. */
    List<String> traits(String accountId) {
        List<String> out = new ArrayList<>();
        for (String row :
                db.queryForList("select traits from amber_story_signals where account_id=?", String.class, accountId))
            for (String trait : split(row)) if (!out.contains(trait)) out.add(trait);
        return out;
    }

    /** "You both value ambition": one reason per trait both people share through their stories. */
    static List<String> sharedReasons(List<String> mine, List<String> theirs) {
        return StorySignals.TRAITS.stream()
                .filter(mine::contains)
                .filter(theirs::contains)
                .map(trait -> "You both value " + trait)
                .toList();
    }

    private static List<String> split(String value) {
        return value == null || value.isBlank()
                ? List.of()
                : Arrays.stream(value.split(","))
                        .map(String::strip)
                        .filter(s -> !s.isEmpty())
                        .toList();
    }
}

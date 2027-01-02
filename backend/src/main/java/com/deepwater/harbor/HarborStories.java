package com.deepwater.harbor;

import com.deepwater.platform.story.StoryProduct;
import com.deepwater.platform.story.StoryShared;
import com.deepwater.platform.story.StorySignals;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;

/**
 * Harbor's part of "Your story": while the person shares a story with Harbor, it suggests a headline (the
 * profession), skills for the talent profile and a short "career story" paragraph for the CV. Nothing is saved to the
 * profile until the person confirms it.
 */
@Service
public class HarborStories {
    private final JdbcTemplate db;
    private final TalentProfileService profiles;

    public HarborStories(JdbcTemplate db, TalentProfileService profiles) {
        this.db = db;
        this.profiles = profiles;
    }

    /** What Harbor suggests; {@code skills} are only the ones not yet on the profile. Null fields mean nothing to add. */
    public record Suggestion(String storyId, String profession, List<String> skills, String careerStory) {}

    /** What the person confirmed: any of the three may be left out. */
    public record Accept(String storyId, String headline, List<String> skills, String careerStory) {}

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onStoryShared(StoryShared event) {
        var signals = event.signalsFor(StoryProduct.HARBOR);
        if (signals.isEmpty()) {
            db.update("delete from harbor_story_suggestions where story_id=?", event.storyId());
            return;
        }
        StorySignals s = signals.get();
        String skills = String.join(",", catalogSkills(s));
        String traits = String.join(",", s.traits());
        if (db.update(
                        "update harbor_story_suggestions set profession=?,skills=?,traits=?,life_event=?,updated_at=current_timestamp where story_id=?",
                        s.profession(),
                        skills,
                        traits,
                        s.lifeEvent(),
                        event.storyId())
                == 0)
            db.update(
                    "insert into harbor_story_suggestions(story_id,account_id,profession,skills,traits,life_event) values(?,?,?,?,?,?)",
                    event.storyId(),
                    event.accountId(),
                    s.profession(),
                    skills,
                    traits,
                    s.lifeEvent());
    }

    /** The newest suggestion the person has not dismissed, or null. */
    public Suggestion suggestion(String accountId) {
        TalentProfile profile = profiles.profile(accountId);
        Set<String> have = new LinkedHashSet<>();
        profile.skills().forEach(skill -> have.add(skill.toLowerCase(Locale.ROOT)));
        return db
                .query(
                        "select * from harbor_story_suggestions where account_id=? and dismissed=false order by updated_at desc limit 1",
                        (rs, row) -> {
                            String profession = rs.getString("profession");
                            List<String> skills = split(rs.getString("skills")).stream()
                                    .filter(skill -> !have.contains(skill.toLowerCase(Locale.ROOT)))
                                    .toList();
                            return new Suggestion(
                                    rs.getString("story_id"),
                                    profession,
                                    skills,
                                    careerStory(
                                            profession,
                                            split(rs.getString("traits")),
                                            rs.getString("life_event"),
                                            split(rs.getString("skills"))));
                        },
                        accountId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    /** Saves what the person ticked into the talent profile and closes the suggestion. */
    @Transactional
    public TalentProfile accept(String accountId, Accept accept) {
        Suggestion suggestion = suggestion(accountId);
        if (suggestion == null || !suggestion.storyId().equals(accept.storyId()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no story suggestion to save.");
        TalentProfile current = profiles.profile(accountId);
        List<String> skills = new ArrayList<>(current.skills());
        if (accept.skills() != null)
            for (String skill : accept.skills())
                // Only skills Harbor suggested can be added this way.
                if (suggestion.skills().contains(skill) && !skills.contains(skill)) skills.add(skill);
        String headline = accept.headline() != null && accept.headline().equals(suggestion.profession())
                ? capitalise(suggestion.profession())
                : current.headline();
        String summary = current.summary();
        if (accept.careerStory() != null && !accept.careerStory().isBlank()) {
            String story = accept.careerStory().strip();
            if (story.length() > 600)
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Keep the career story under 600 characters.");
            summary = summary == null || summary.isBlank() ? story : summary + "\n\n" + story;
        }
        TalentProfile saved = profiles.update(
                accountId,
                new TalentProfileService.ProfileInput(
                        headline,
                        summary,
                        skills,
                        current.yearsExperience(),
                        current.languages(),
                        current.citizenship(),
                        current.targetCountries(),
                        current.remotePreference()));
        dismiss(accountId, suggestion.storyId());
        return saved;
    }

    public void dismiss(String accountId, String storyId) {
        db.update(
                "update harbor_story_suggestions set dismissed=true where account_id=? and story_id=?",
                accountId,
                storyId);
    }

    /**
     * Skills from the story in Harbor's catalog spelling (so they match job postings), plus catalog skills the
     * profession names, such as "Java" in "java developer".
     */
    static List<String> catalogSkills(StorySignals s) {
        Set<String> out = new LinkedHashSet<>(SkillCatalog.normalise(s.skills()));
        if (s.profession() != null) out.addAll(SkillCatalog.find(s.profession()));
        return List.copyOf(out);
    }

    /**
     * A short paragraph built only from the signals, so it never says more than the story did. The person edits it
     * before it goes into the CV summary.
     */
    static String careerStory(String profession, List<String> traits, String lifeEvent, List<String> skills) {
        List<String> sentences = new ArrayList<>();
        if (profession != null) sentences.add("I work as " + article(profession) + " " + profession + ".");
        String event = switch (lifeEvent == null ? "" : lifeEvent) {
            case "MOVED_COUNTRY" -> "Moving to a new country taught me to adapt fast and start again with energy.";
            case "NEW_JOB" -> "Starting a new job recently showed me how quickly I learn a new team and its tools.";
            case "LOST_JOB" -> "Losing a job made me rethink what I want, and I came back more focused.";
            case "GRADUATION" -> "I have just finished my studies and I am ready to put them to work.";
            case "STARTED_BUSINESS" -> "Running my own business taught me to own results from start to finish.";
            case "LEARNING_LANGUAGE" -> "I am learning the local language, so I can work with everyone in it.";
            case "NEW_BABY" -> "Becoming a parent taught me to plan well and stay calm under pressure.";
            default -> null;
        };
        if (event != null) sentences.add(event);
        if (!traits.isEmpty()) sentences.add("People know me for my " + joined(traits) + ".");
        if (!skills.isEmpty()) sentences.add("I bring " + joined(skills) + ".");
        return sentences.isEmpty() ? null : String.join(" ", sentences);
    }

    private static String joined(List<String> words) {
        if (words.size() == 1) return words.getFirst();
        return String.join(", ", words.subList(0, words.size() - 1)) + " and " + words.getLast();
    }

    private static String article(String word) {
        return "aeiou".indexOf(Character.toLowerCase(word.charAt(0))) >= 0 ? "an" : "a";
    }

    private static String capitalise(String text) {
        return text == null || text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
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

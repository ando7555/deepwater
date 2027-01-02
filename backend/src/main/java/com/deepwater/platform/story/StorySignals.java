package com.deepwater.platform.story;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What a story says about the person, in a small fixed vocabulary so every product can use it without reading the
 * story itself. Whoever reads the story (the AI model or {@link RuleStoryReader}) only proposes values; {@link #clean}
 * keeps those that fit the vocabulary and the limits, so model output never reaches a product unchecked.
 *
 * @param traits     a subset of {@link #TRAITS}
 * @param profession plain words such as "nurse", or null
 * @param lifeEvent  one of {@link #LIFE_EVENTS}, or null
 * @param occasion   one of {@link #OCCASIONS}, or null: an event coming up that someone might dress for
 * @param styleWords up to {@link #MAX_WORDS} single words about look or mood, such as "elegant"
 * @param skills     up to {@link #MAX_WORDS} work skills the story mentions, such as "cooking"
 */
public record StorySignals(
        List<String> traits,
        String profession,
        String lifeEvent,
        String occasion,
        List<String> styleWords,
        List<String> skills) {
    public static final List<String> TRAITS = List.of("charisma", "ambition", "humour", "empathy", "curiosity");
    public static final List<String> LIFE_EVENTS = List.of(
            "MOVED_COUNTRY",
            "NEW_JOB",
            "LOST_JOB",
            "GRADUATION",
            "WEDDING",
            "NEW_BABY",
            "STARTED_BUSINESS",
            "LEARNING_LANGUAGE",
            "LOSS",
            "TRAVEL");
    public static final List<String> OCCASIONS =
            List.of("GRADUATION", "WEDDING", "JOB_INTERVIEW", "FIRST_DATE", "PARTY", "TRAVEL", "WORK", "EVERYDAY");
    public static final int MAX_WORDS = 5;
    static final int MAX_PROFESSION = 40;
    private static final int MAX_WORD = 24;

    public static final StorySignals NONE = new StorySignals(List.of(), null, null, null, List.of(), List.of());

    public StorySignals {
        traits = traits == null ? List.of() : List.copyOf(traits);
        styleWords = styleWords == null ? List.of() : List.copyOf(styleWords);
        skills = skills == null ? List.of() : List.copyOf(skills);
    }

    /** Keeps only values that fit the vocabulary and limits; anything else is dropped, never passed on. */
    public static StorySignals clean(
            List<String> traits,
            String profession,
            String lifeEvent,
            String occasion,
            List<String> styleWords,
            List<String> skills) {
        return new StorySignals(
                pick(traits, TRAITS, false),
                words(profession, MAX_PROFESSION),
                one(lifeEvent, LIFE_EVENTS),
                one(occasion, OCCASIONS),
                singleWords(styleWords),
                phrases(skills));
    }

    /** "MOVED_COUNTRY" -> "moved country", for reasons and screens. */
    public static String label(String code) {
        return code == null ? null : code.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    public boolean isEmpty() {
        return traits.isEmpty()
                && profession == null
                && lifeEvent == null
                && occasion == null
                && styleWords.isEmpty()
                && skills.isEmpty();
    }

    private static List<String> pick(List<String> values, List<String> allowed, boolean upper) {
        if (values == null) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null) continue;
            String v = value.strip();
            v = upper ? v.toUpperCase(Locale.ROOT) : v.toLowerCase(Locale.ROOT);
            if (allowed.contains(v)) out.add(v);
        }
        return List.copyOf(out);
    }

    private static String one(String value, List<String> allowed) {
        if (value == null) return null;
        String v = value.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return allowed.contains(v) ? v : null;
    }

    /** Letters, spaces, apostrophes and hyphens only, lower case, at most {@code max} characters. */
    static String words(String value, int max) {
        if (value == null) return null;
        String v = value.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (v.isEmpty() || v.length() > max || !v.matches("[\\p{L}][\\p{L} '\\-]*")) return null;
        return v;
    }

    private static List<String> singleWords(List<String> values) {
        if (values == null) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String value : values) {
            String word = words(value, MAX_WORD);
            if (word != null && !word.contains(" ")) out.add(word);
            if (out.size() == MAX_WORDS) break;
        }
        return List.copyOf(out);
    }

    private static List<String> phrases(List<String> values) {
        if (values == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String value : values) {
            String phrase = words(value, MAX_PROFESSION);
            if (phrase != null && !out.contains(phrase)) out.add(phrase);
            if (out.size() == MAX_WORDS) break;
        }
        return List.copyOf(out);
    }
}

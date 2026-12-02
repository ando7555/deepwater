package com.deepwater.writing;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The fixed rules of a check: counting words, the length deduction and the final percent. No AI here. */
public final class WritingRules {
    private static final String OTHER = "OTHER";
    static final Set<String> MARK_TYPES = Set.of("SPELLING", "CAPITALS", "GRAMMAR", "WORD", "PUNCTUATION", OTHER);
    static final Set<String> LEVELS = Set.of("A1", "A2", "B1", "B2", "C1");
    static final int MAX_PENALTY = 30;

    private WritingRules() {}

    /** Words as a teacher counts them: groups of letters or digits; dashes and punctuation alone are not words. */
    public static int countWords(String text) {
        if (text == null || text.isBlank()) return 0;
        int count = 0;
        for (String part : text.strip().split("\\s+")) if (part.codePoints().anyMatch(Character::isLetterOrDigit)) count++;
        return count;
    }

    /**
     * 1 percentage point per missing word below the minimum, and 1 point per 5 words beyond 10% over the maximum,
     * capped at {@value #MAX_PENALTY}. A teacher can change the final percent when verifying.
     */
    public static int penalty(int words, int min, int max) {
        if (words < min) return Math.min(MAX_PENALTY, min - words);
        int allowed = max + Math.max(1, max / 10);
        if (words > allowed) return Math.min(MAX_PENALTY, (words - allowed + 4) / 5);
        return 0;
    }

    public static int score(WritingCheck.Criteria criteria, int penalty) {
        return Math.clamp((long) criteria.total() - penalty, 0, 100);
    }

    static WritingCheck.Criteria clamp(WritingCheck.Criteria c) {
        if (c == null) return new WritingCheck.Criteria(0, 0, 0, 0);
        return new WritingCheck.Criteria(Math.clamp(c.task(), 0, 25), Math.clamp(c.coherence(), 0, 25),
                Math.clamp(c.vocabulary(), 0, 25), Math.clamp(c.grammar(), 0, 25));
    }

    static String markType(String type) {
        String upper = type == null ? OTHER : type.strip().toUpperCase(Locale.ROOT);
        return MARK_TYPES.contains(upper) ? upper : OTHER;
    }

    static String cut(String text, int max) {
        if (text == null) return null;
        String clean = text.strip();
        if (clean.isEmpty()) return null;
        return clean.length() <= max ? clean : clean.substring(0, max) + "…";
    }

    static List<String> cutAll(List<String> items, int maxItems, int maxChars) {
        return items == null ? List.of() : items.stream().map(item -> cut(item, maxChars)).filter(item -> item != null).limit(maxItems).toList();
    }
}

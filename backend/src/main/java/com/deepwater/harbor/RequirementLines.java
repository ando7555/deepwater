package com.deepwater.harbor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The posting's own requirement lines, word for word: bullet points and sentences that say what the employer
 * expects ("3+ years of Java", "You have worked with stakeholders"). Harbor shows these beside any AI summary so
 * a person can always read the criteria without AI rewriting them.
 */
final class RequirementLines {
    static final int MAX = 12;
    private static final Pattern ASKS = Pattern.compile(
            "(experience|you have|you are|you bring|you will|must|required|requirement|proficien|knowledge of|familiar"
                    + "|degree|years|skills|we expect|looking for|qualif|ability to|understanding of|fluent|nice to have)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPLIT = Pattern.compile("\\r?\\n|(?<=[.!?;])\\s+(?=[A-Z•*-])|\\s+[•·]\\s+");
    private static final Pattern BULLET = Pattern.compile("^[\\s•·*\\-–—]+");

    private RequirementLines() {}

    static List<String> read(String description) {
        if (description == null || description.isBlank()) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String raw : SPLIT.split(description)) {
            String line = BULLET.matcher(raw).replaceFirst("").strip();
            if (line.length() < 15 || line.length() > 300 || line.endsWith(":") || heading(line)) continue;
            if (ASKS.matcher(line).find()) out.add(line);
            if (out.size() == MAX) break;
        }
        return new ArrayList<>(out);
    }

    /** A short line in Title Case with no full stop ("The Impact You Will Have") is a heading, not a requirement. */
    static boolean heading(String line) {
        String[] words = line.split("\\s+");
        if (words.length > 8 || line.endsWith(".")) return false;
        for (String word : words) if (!word.isEmpty() && !Character.isUpperCase(word.codePointAt(0))) return false;
        return true;
    }
}

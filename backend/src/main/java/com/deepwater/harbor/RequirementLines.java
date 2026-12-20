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
    private static final Pattern BULLET = Pattern.compile("^[\\s•·*\\-–—]+");

    private RequirementLines() {}

    static List<String> read(String description) {
        if (description == null || description.isBlank()) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String raw : pieces(description)) {
            String line = BULLET.matcher(raw).replaceFirst("").strip();
            if (line.length() < 15 || line.length() > 300 || line.endsWith(":") || heading(line)) continue;
            if (ASKS.matcher(line).find()) out.add(line);
            if (out.size() == MAX) break;
        }
        return new ArrayList<>(out);
    }

    /**
     * Splits on line breaks, on " • " / " · " bullets and after a sentence end (. ! ? ;) followed by space and a
     * capital or bullet. Hand-written, not a regex, so long descriptions cannot cause backtracking.
     */
    static List<String> pieces(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (c == '\n') {
                out.add(text.substring(start, i));
                start = ++i;
                continue;
            }
            if (Character.isWhitespace(c)) {
                int end = skipSpace(text, i);
                if (end < n
                        && end > i
                        && isDot(text.charAt(end))
                        && end + 1 < n
                        && Character.isWhitespace(text.charAt(end + 1))) {
                    out.add(text.substring(start, i));
                    start = skipSpace(text, end + 1);
                    i = start;
                    continue;
                }
                if (i > 0 && ".!?;".indexOf(text.charAt(i - 1)) >= 0 && end < n && startsItem(text.charAt(end))) {
                    out.add(text.substring(start, i));
                    start = end;
                }
                i = end;
                continue;
            }
            i++;
        }
        out.add(text.substring(start));
        return out;
    }

    private static int skipSpace(String text, int from) {
        int i = from;
        while (i < text.length() && text.charAt(i) != '\n' && Character.isWhitespace(text.charAt(i))) i++;
        return i;
    }

    private static boolean isDot(char c) {
        return c == '•' || c == '·';
    }

    private static boolean startsItem(char c) {
        return (c >= 'A' && c <= 'Z') || c == '•' || c == '*' || c == '-';
    }

    /** A short line in Title Case with no full stop ("The Impact You Will Have") is a heading, not a requirement. */
    static boolean heading(String line) {
        String[] words = line.split("\\s+");
        if (words.length > 8 || line.endsWith(".")) return false;
        for (String word : words) if (!word.isEmpty() && !Character.isUpperCase(word.codePointAt(0))) return false;
        return true;
    }
}

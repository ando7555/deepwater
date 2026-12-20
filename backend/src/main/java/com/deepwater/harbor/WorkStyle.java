package com.deepwater.harbor;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What a posting says about how the work is done: AI-assisted coding (Copilot, coding agents, "AI-first"), strategic
 * or cross-functional work (stakeholders, roadmap, architecture decisions), both, or neither. Read with plain phrase
 * rules on the posting's own text, no AI; {@code aiCoding} and {@code strategic} are the phrases that were found, so
 * the label can always be checked against the posting.
 */
public record WorkStyle(String lean, List<String> aiCoding, List<String> strategic) {
    public static final String AI_CODING = "AI_CODING";
    public static final String STRATEGIC = "STRATEGIC";
    public static final String MIXED = "MIXED";
    public static final String NOT_STATED = "NOT_STATED";

    private static final List<String> AI_PHRASES = List.of(
            "github copilot",
            "copilot",
            "ai-assisted",
            "ai assisted",
            "ai-augmented",
            "ai coding",
            "coding assistant",
            "coding agents",
            "ai agents",
            "agentic",
            "claude code",
            "cursor ide",
            "vibe coding",
            "prompt engineering",
            "ai-first",
            "ai first",
            "ai-native",
            "ai native",
            "ai-powered development",
            "ai tools",
            "genai tools",
            "llm-assisted",
            "ai pair programming");
    private static final List<String> STRATEGIC_PHRASES = List.of(
            "stakeholders",
            "stakeholder",
            "roadmap",
            "cross-functional",
            "cross functional",
            "strategy",
            "strategic",
            "business requirements",
            "discovery",
            "mentoring",
            "mentor",
            "architecture decisions",
            "system design",
            "technical direction",
            "product vision",
            "workshops",
            "facilitate",
            "domain experts",
            "trade-offs");
    private static final List<Pattern> AI = patterns(AI_PHRASES);
    private static final List<Pattern> STRATEGY = patterns(STRATEGIC_PHRASES);

    public static WorkStyle read(Job job) {
        String text = job.title() + "\n" + String.join(" ", job.tags()) + "\n" + job.description();
        List<String> ai = found(text, AI_PHRASES, AI);
        List<String> strategic = found(text, STRATEGIC_PHRASES, STRATEGY);
        String lean;
        if (!ai.isEmpty() && !strategic.isEmpty()) lean = MIXED;
        else if (!ai.isEmpty()) lean = AI_CODING;
        else if (strategic.size() >= 2) lean = STRATEGIC;
        else lean = NOT_STATED;
        return new WorkStyle(lean, ai, strategic);
    }

    /** Up to four phrases, skipping a shorter phrase when a longer one containing it was already found. */
    private static List<String> found(String text, List<String> phrases, List<Pattern> patterns) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < phrases.size() && out.size() < 4; i++) {
            String phrase = phrases.get(i);
            if (out.stream().anyMatch(f -> f.contains(phrase))) continue;
            if (patterns.get(i).matcher(text).find()) out.add(phrase);
        }
        return List.copyOf(out);
    }

    private static List<Pattern> patterns(List<String> phrases) {
        return phrases.stream()
                .map(p -> Pattern.compile(
                        "(?<![\\p{L}\\p{N}])" + Pattern.quote(p) + "(?![\\p{L}\\p{N}])",
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
                .toList();
    }
}

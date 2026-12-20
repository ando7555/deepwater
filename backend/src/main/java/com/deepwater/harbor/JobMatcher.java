package com.deepwater.harbor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Scores how well a posting fits a talent profile, from 0 to 100, and says why in plain sentences.
 * The rule is deliberately simple so a person can check it:
 * up to 60 points for skills (each skill from the profile the posting mentions, capped at five),
 * up to 25 for the job title sharing words with the person's headline,
 * and 15 when the posting is in one of the person's target countries (or remote, when they accept remote).
 * Visa questions never change the score; they are filters and labels, so a good match is not hidden.
 * <p>
 * With a career move ({@link CareerPivot.Track}) the title points go to postings whose title is a role of that move
 * ("Solution architect" for Architecture) instead of to titles that share words with the headline, and "missing"
 * lists the move's skills that the posting asks for. Without one the rule is exactly the one above.
 * Every score comes with its {@link Part parts}: the points of each rule and the evidence behind them.
 */
public final class JobMatcher {
    private static final Set<String> TITLE_STOP_WORDS = Set.of(
            "and", "or", "the", "a", "an", "of", "for", "in", "at", "to", "with", "m", "w", "d", "f", "x", "senior",
            "junior", "mid", "level", "remote", "hybrid", "full", "time", "part");

    private JobMatcher() {}

    public static Match match(TalentProfile profile, Job job) {
        return match(Skills.of(profile), job, JobFacts.of(job));
    }

    /**
     * The same rule, with the posting's text already read ({@link JobFacts}) and the person's skills already looked up
     * in the catalog ({@link Skills}), so ranking many postings runs no regular expression for catalog skills.
     */
    static Match match(Skills skills, Job job, JobFacts facts) {
        return match(skills, job, facts, null);
    }

    /** The same rule for a career move; {@code pivot} null is the standard rule. */
    static Match match(Skills skills, Job job, JobFacts facts, CareerPivot.Track pivot) {
        TalentProfile profile = skills.profile();
        List<String> matched = matchedSkills(skills, job, facts);
        List<String> asked = pivot == null
                ? facts.titleSkills()
                : pivot.skills().stream().filter(facts.textSkills()::contains).toList();
        List<String> missing = asked.stream()
                .filter(skill -> !skills.lowerCase().contains(skill.toLowerCase(Locale.ROOT)))
                .limit(4)
                .toList();

        int skillTarget = Math.clamp(profile.skills().size(), 1, 5);
        int skillPoints =
                profile.skills().isEmpty() ? 0 : Math.round(60f * Math.min(matched.size(), skillTarget) / skillTarget);

        String pivotTitle = pivot == null ? null : pivot.titleMatch(job.title());
        List<String> sharedTitleWords = pivot == null ? sharedWords(profile.headline(), job.title()) : List.of();
        int titlePoints = pivot != null
                ? (pivotTitle == null ? 0 : 25)
                : sharedTitleWords.isEmpty() ? 0 : Math.min(25, 13 + 6 * (sharedTitleWords.size() - 1));

        boolean inTarget =
                job.countryCode() != null && profile.targetCountries().contains(job.countryCode());
        boolean remoteOk = job.remote() && !"ONSITE".equals(profile.remotePreference());
        int placePoints = inTarget || remoteOk || profile.targetCountries().isEmpty() ? 15 : 0;

        var permit = WorkPermitRules.need(WorkPermitRules.citizenship(profile.citizenship()), job.countryCode());

        List<String> reasons = new ArrayList<>();
        if (!matched.isEmpty())
            reasons.add("Mentions " + matched.size() + " of your skills: "
                    + String.join(", ", matched.subList(0, Math.min(6, matched.size()))) + ".");
        else if (!profile.skills().isEmpty()) reasons.add("Mentions none of the skills in your profile.");
        if (!sharedTitleWords.isEmpty())
            reasons.add("Title shares \"" + String.join(" ", sharedTitleWords) + "\" with your headline.");
        if (pivotTitle != null)
            reasons.add("Fits your move to " + pivot.label() + ": the title says \"" + pivotTitle + "\".");
        if (inTarget) reasons.add("In " + Countries.name(job.countryCode()) + ", one of your target countries.");
        else if (remoteOk) reasons.add("Remote, which you said you accept.");
        if (!missing.isEmpty())
            reasons.add((pivot == null ? "Asks for skills not in your profile: " : "Gap to close for this move: ")
                    + String.join(", ", missing) + ".");

        List<Part> parts = List.of(
                new Part(
                        "SKILLS",
                        skillPoints,
                        60,
                        matched.isEmpty()
                                ? List.of("None of your " + profile.skills().size() + " skills appear in the posting.")
                                : List.of(matched.size() + " of your skills appear in the posting: "
                                        + String.join(", ", matched) + ".")),
                new Part("TITLE", titlePoints, 25, titleEvidence(pivot, pivotTitle, sharedTitleWords, job.title())),
                new Part("PLACE", placePoints, 15, List.of(placeEvidence(profile, job, inTarget, remoteOk))));
        return new Match(
                Math.min(100, skillPoints + titlePoints + placePoints),
                matched,
                missing,
                reasons,
                permit.name(),
                parts);
    }

    private static List<String> titleEvidence(
            CareerPivot.Track pivot, String pivotTitle, List<String> shared, String title) {
        if (pivot != null)
            return List.of(
                    pivotTitle == null
                            ? "\"" + title + "\" is not one of the " + pivot.label() + " titles Harbor knows."
                            : "\"" + title + "\" contains \"" + pivotTitle + "\", one of the " + pivot.label()
                                    + " titles.");
        return List.of(
                shared.isEmpty()
                        ? "\"" + title + "\" shares no word with your headline."
                        : "\"" + title + "\" shares " + shared.size() + (shared.size() == 1 ? " word" : " words")
                                + " with your headline: " + String.join(", ", shared) + ".");
    }

    private static String placeEvidence(TalentProfile profile, Job job, boolean inTarget, boolean remoteOk) {
        if (inTarget) return Countries.name(job.countryCode()) + " is one of your target countries.";
        if (remoteOk) return "Remote, and you accept remote work.";
        if (profile.targetCountries().isEmpty()) return "You have not chosen target countries, so every place counts.";
        return (job.countryCode() == null ? "No country given" : Countries.name(job.countryCode()))
                + " is not one of your target countries.";
    }

    static List<String> sharedWords(String headline, String title) {
        if (headline == null || headline.isBlank() || title == null) return List.of();
        Set<String> titleWords = words(title);
        return words(headline).stream().filter(titleWords::contains).toList();
    }

    private static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}+#]+"))
                .filter(word -> word.length() > 1 && !TITLE_STOP_WORDS.contains(word))
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    /** The person's skills that the posting mentions, in the person's order. */
    private static List<String> matchedSkills(Skills skills, Job job, JobFacts facts) {
        List<String> own = skills.profile().skills();
        List<String> matched = new ArrayList<>();
        for (int i = 0; i < own.size(); i++) {
            String canonical = skills.canonical().get(i);
            boolean mentioned = canonical != null
                    ? facts.textSkills().contains(canonical)
                    : SkillCatalog.mentions(
                            job.title() + "\n" + String.join(" ", job.tags()) + "\n" + job.description(), own.get(i));
            if (mentioned) matched.add(own.get(i));
        }
        return matched;
    }

    /** The person's skills, looked up once per search: the catalog name of each (null when the catalog lacks it). */
    record Skills(TalentProfile profile, List<String> canonical, Set<String> lowerCase) {
        static Skills of(TalentProfile profile) {
            List<String> canonical = new ArrayList<>();
            for (String skill : profile.skills())
                canonical.add(SkillCatalog.known(skill) ? SkillCatalog.canonical(skill) : null);
            Set<String> lower = profile.skills().stream()
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            return new Skills(profile, canonical, lower);
        }
    }

    public record Match(
            int score,
            List<String> matchedSkills,
            List<String> missingSkills,
            List<String> reasons,
            String workPermit,
            List<Part> parts) {}

    /**
     * One rule of the score: SKILLS (up to 60), TITLE (up to 25) or PLACE (up to 15), the points it gave and the
     * evidence it used. Parts always come from these fixed rules, never from AI.
     */
    public record Part(String rule, int points, int max, List<String> evidence) {}
}

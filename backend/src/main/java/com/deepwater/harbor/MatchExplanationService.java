package com.deepwater.harbor;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The open "Why this score" view of one match. Everything but {@link Ai} comes from Harbor's fixed rules: the score's
 * parts with their evidence, the matched and missing skills, the posting's own requirement lines (word for word) and
 * its work style. The AI part is only added when the person asks for it, is labelled with the company and model that
 * wrote it, and falls back to an honest "not available" when the model is off or fails.
 */
@Service
public class MatchExplanationService {
    private static final Logger log = LoggerFactory.getLogger(MatchExplanationService.class);
    public static final String RULES = "RULES";
    public static final String AI = "AI";

    private final JobSearchService search;
    private final MatchExplainer explainer;

    public MatchExplanationService(JobSearchService search, MatchExplainer explainer) {
        this.search = search;
        this.explainer = explainer;
    }

    /** The explanation, or null when Harbor does not hold this posting. */
    public Explanation explain(String accountId, String jobId, String pivotId, boolean withAi) {
        JobSearchService.Scored scored = search.score(accountId, jobId, pivotId);
        if (scored == null) return null;
        Job job = scored.job();
        JobMatcher.Match match = scored.match();
        List<String> requirements = RequirementLines.read(job.description());
        CareerPivot.Track pivot = scored.pivot();
        return new Explanation(
                job.id(),
                match.score(),
                RULES,
                match.parts(),
                match.matchedSkills(),
                match.missingSkills(),
                requirements,
                scored.facts().workStyle(),
                pivot == null ? null : pivot.label(),
                CareerPivot.translate(scored.profile(), pivot),
                withAi ? ai(job, match, requirements, pivot) : notAsked());
    }

    private Ai notAsked() {
        return new Ai(
                false,
                explainer.available(),
                explainer.sharesWith(),
                explainer.model(),
                null,
                null,
                null,
                List.of(),
                null);
    }

    private Ai ai(Job job, JobMatcher.Match match, List<String> requirements, CareerPivot.Track pivot) {
        if (!explainer.available())
            return new Ai(
                    false,
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    List.of(),
                    "AI explanations are off on this server, so only the rules are shown.");
        try {
            var view = explainer.explain(new MatchExplainer.Input(
                    job.title(),
                    job.company(),
                    Countries.name(job.countryCode()),
                    requirements,
                    match.matchedSkills(),
                    match.missingSkills(),
                    pivot == null ? null : pivot.label()));
            return new Ai(
                    true,
                    true,
                    explainer.sharesWith(),
                    explainer.model(),
                    view.summary(),
                    view.workStyle(),
                    view.workStyleWhy(),
                    view.talkingPoints(),
                    null);
        } catch (RuntimeException ex) {
            log.warn("Harbor AI explanation failed for {}: {}", job.id(), ex.toString());
            return new Ai(
                    false,
                    true,
                    explainer.sharesWith(),
                    explainer.model(),
                    null,
                    null,
                    null,
                    List.of(),
                    "The AI did not answer in time, so only the rules are shown. Try again later.");
        }
    }

    /**
     * {@code source} is RULES: the score, parts, skills, requirement lines and work style never come from AI.
     * {@code requirements} are the posting's own lines, not rewritten. {@code ai} is the optional AI layer.
     */
    public record Explanation(
            String jobId,
            int score,
            String source,
            List<JobMatcher.Part> parts,
            List<String> matchedSkills,
            List<String> missingSkills,
            List<String> requirements,
            WorkStyle workStyle,
            String careerMove,
            List<CareerPivot.Bridge> translated,
            Ai ai) {}

    /**
     * The AI layer. {@code used} says whether a model wrote anything here; {@code available} whether one is set up;
     * {@code sharesWith} and {@code model} name who wrote it. {@code note} explains why there is no AI text.
     */
    public record Ai(
            boolean used,
            boolean available,
            String sharesWith,
            String model,
            String summary,
            String workStyle,
            String workStyleWhy,
            List<String> talkingPoints,
            String note) {}
}

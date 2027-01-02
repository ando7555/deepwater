package com.deepwater.harbor;

import java.util.List;

/**
 * The port that asks a hosted model (Gemini free tier by default) to explain one match in plain words. It only ever
 * adds a labelled AI layer on top of the rule-based score: it never changes the score, the matched skills or the
 * posting's requirement lines. {@link #OFF} when no model is configured; implementations may throw, and the caller
 * then shows the rules alone.
 */
public interface MatchExplainer {
    MatchExplainer OFF = new MatchExplainer() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String sharesWith() {
            return null;
        }

        @Override
        public String model() {
            return null;
        }

        @Override
        public AiView explain(Input input) {
            throw new IllegalStateException("AI explanations are off.");
        }
    };

    boolean available();

    /** The company that receives the input, for example "Google". */
    String sharesWith();

    /** The model's name, shown beside everything it wrote. */
    String model();

    AiView explain(Input input);

    /**
     * What goes to the model: the posting (title, employer, country, its requirement lines) and the names of the
     * matched and missing skills. Never the person's name, email, CV text or account id.
     */
    record Input(
            String title,
            String company,
            String country,
            List<String> requirements,
            List<String> matchedSkills,
            List<String> missingSkills,
            String careerMove) {}

    /**
     * What the model proposed, after cleaning: a short summary, its reading of the work style (one of the
     * {@link WorkStyle} leans) with a reason, and up to three ways to present the person's experience.
     */
    record AiView(String summary, String workStyle, String workStyleWhy, List<String> talkingPoints) {}
}

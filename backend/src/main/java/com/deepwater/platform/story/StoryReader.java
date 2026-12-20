package com.deepwater.platform.story;

/**
 * The port that reads a story into {@link StorySignals}. The hosted-model reader may throw; {@link StoryService}
 * then falls back to {@link RuleStoryReader}. {@link #OFF} when no model is configured.
 */
public interface StoryReader {
    StoryReader OFF = new StoryReader() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String sharesWith() {
            return null;
        }

        @Override
        public StorySignals read(String text, String language) {
            return StorySignals.NONE;
        }
    };

    boolean available();

    /** The company that receives the story text, for example "Google". */
    String sharesWith();

    /** Signals as the reader proposes them; callers still pass them through {@link StorySignals#clean}. */
    StorySignals read(String text, String language);
}

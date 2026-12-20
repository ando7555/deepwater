package com.deepwater.echo;

import java.util.List;

/**
 * The port that turns a person's own story into a lesson in the language they learn. The same shape for every
 * language. {@link #OFF} when no model is configured: then only the ready stories have lessons.
 */
public interface StoryTranslator {
    StoryTranslator OFF = new StoryTranslator() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String sharesWith() {
            return null;
        }

        @Override
        public Draft translate(String text, String languageName) {
            throw new IllegalStateException("No model configured.");
        }
    };

    boolean available();

    /** The company that receives the story text, for example "Google". */
    String sharesWith();

    /** May throw. The result is untrusted: {@link StoryLessonService} clips and checks it. */
    Draft translate(String text, String languageName);

    record Chunk(String phrase, String meaning) {}

    record Retell(String past, String future, String thirdPerson) {}

    /** The story in the target language, its key chunks and three retellings, as the model wrote them. */
    record Draft(String text, List<Chunk> chunks, Retell retell) {}
}

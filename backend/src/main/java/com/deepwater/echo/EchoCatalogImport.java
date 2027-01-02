package com.deepwater.echo;

import java.util.List;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Imports all checked-in catalog lessons as private drafts on empty databases.
 * All lesson text lives in the JSON files under echo/catalog/; runtime edits are stored in SQL.
 */
@Configuration
class EchoCatalogImport {
    @Bean
    ApplicationRunner importStarterDraft(JdbcTemplate db, ObjectMapper json, TransactionTemplate transactions) {
        return args -> {
            var resolver = new org.springframework.core.io.support.PathMatchingResourcePatternResolver();
            Resource[] catalogs = resolver.getResources("classpath:echo/catalog/*.json");
            for (Resource resource : catalogs) {
                transactions.executeWithoutResult(status -> {
                    try {
                        importLesson(
                                db, json.readValue(resource.getInputStream().readAllBytes(), LessonSeed.class));
                    } catch (Exception ex) {
                        status.setRollbackOnly();
                        throw new IllegalStateException(
                                "Could not import catalog lesson: " + resource.getFilename(), ex);
                    }
                });
            }
        };
    }

    /**
     * Inserts one catalog lesson as a draft, unless a lesson with its id already exists. An existing lesson only gets
     * its story episode filled in, and only while it has none, so a teacher's own story is never overwritten.
     */
    private static void importLesson(JdbcTemplate db, LessonSeed lesson) {
        Integer exists = db.queryForObject("select count(*) from echo_lessons where id=?", Integer.class, lesson.id());
        if (exists != null && exists > 0) {
            fillMissingStory(db, lesson);
            return;
        }
        db.update(
                "insert into echo_lessons(id,language_code,title,level,topic,objective,explanation,"
                        + "source_reference,content_status,skill_key,sort_order,review_status,version) values(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                lesson.id(),
                lesson.languageCode(),
                lesson.title(),
                lesson.level(),
                lesson.topic(),
                lesson.objective(),
                lesson.explanation(),
                lesson.sourceReference(),
                "Starter catalog — teacher review required",
                lesson.skillKey(),
                lesson.sortOrder() != null ? lesson.sortOrder() : nextSortOrder(db, lesson.languageCode()),
                "DRAFT",
                1);
        int position = 0;
        for (ExerciseSeed exercise : lesson.exercises()) importExercise(db, lesson.id(), ++position, exercise);
        fillMissingStory(db, lesson);
    }

    private static void fillMissingStory(JdbcTemplate db, LessonSeed lesson) {
        StorySeed story = lesson.story();
        if (story == null || story.title() == null || story.text() == null || story.translation() == null) return;
        db.update(
                "update echo_lessons set story_title=?,story_text=?,story_translation=? where id=? and story_text is null",
                story.title(),
                story.text(),
                story.translation(),
                lesson.id());
    }

    private static void importExercise(JdbcTemplate db, String lessonId, int position, ExerciseSeed exercise) {
        String exerciseId = lessonId + "-" + position;
        db.update(
                "insert into echo_exercises(id,lesson_id,position,task_type,prompt,expected_answer,"
                        + "feedback_correct,feedback_incorrect) values(?,?,?,?,?,?,?,?)",
                exerciseId,
                lessonId,
                position,
                exercise.taskType(),
                exercise.prompt(),
                exercise.expectedAnswer(),
                text(exercise.feedbackCorrect()),
                text(exercise.feedbackIncorrect()));
        EchoService.saveAcceptedAnswers(db, exerciseId, exercise.acceptedAnswers());
        int optionPosition = 0;
        for (OptionSeed option : exercise.options() == null ? List.<OptionSeed>of() : exercise.options()) {
            db.update(
                    "insert into echo_exercise_options(exercise_id,option_key,option_text,sort_order) values(?,?,?,?)",
                    exerciseId,
                    option.key(),
                    option.text(),
                    ++optionPosition);
        }
    }

    private static int nextSortOrder(JdbcTemplate db, String languageCode) {
        Integer max = db.queryForObject(
                "select coalesce(max(sort_order),0) from echo_lessons where language_code=?",
                Integer.class,
                languageCode);
        return (max == null ? 0 : max) + 1;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    record LessonSeed(
            String id,
            String languageCode,
            String title,
            String level,
            String topic,
            String objective,
            String explanation,
            String sourceReference,
            String skillKey,
            Integer sortOrder,
            StorySeed story,
            List<ExerciseSeed> exercises) {}

    /** The lesson's episode of the running story: a title, the text in the target language, and an English translation. */
    record StorySeed(String title, String text, String translation) {}

    record ExerciseSeed(
            String taskType,
            String prompt,
            String expectedAnswer,
            List<String> acceptedAnswers,
            String feedbackCorrect,
            String feedbackIncorrect,
            List<OptionSeed> options) {}

    record OptionSeed(String key, String text) {}
}

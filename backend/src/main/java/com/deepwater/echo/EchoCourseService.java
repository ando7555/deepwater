package com.deepwater.echo;

import com.deepwater.echo.EchoService.ExerciseDraft;
import com.deepwater.echo.EchoService.ExerciseOption;
import com.deepwater.echo.EchoService.LessonDraft;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The course seen as levels (A1, A2, B1, PD3 …) instead of single lessons: the owner publishes a whole level with
 * one action, and adds lessons by dropping in a lesson file instead of filling in a form. Learners still only see
 * lessons the owner published.
 */
@Service
public class EchoCourseService {
    static final int MAX_FILE_CHARS = 400_000;
    static final int MAX_LESSONS_PER_FILE = 40;
    private static final String TITLE = "title";
    private static final String LEVEL = "level";
    private static final String OPTIONS = "options";
    private static final String SELECT = "SELECT";
    private static final String TEXT = "TEXT";
    private static final String TRANSFER = "TRANSFER";

    private final JdbcTemplate db;
    private final EchoService echo;
    private final ObjectMapper json;

    public EchoCourseService(JdbcTemplate db, EchoService echo, ObjectMapper json) {
        this.db = db;
        this.echo = echo;
        this.json = json;
    }

    /** "A2 · everyday life" → "A2"; a level without a band is grouped under "Other". */
    public static String bandOf(String level) {
        if (level == null || level.isBlank()) return "OTHER";
        String band = level.split("·", 2)[0].strip().toUpperCase(Locale.ROOT);
        return band.isEmpty() ? "OTHER" : band;
    }

    /** Publishes every draft (and withdrawn lesson) in one level of one language. Returns how many went live. */
    @Transactional
    public LevelPublished publishLevel(String teacherId, String languageCode, String band) {
        if (languageCode == null || !EchoService.COURSE_LANGUAGES.contains(languageCode))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose Danish, German, Polish or Spanish.");
        if (band == null || band.isBlank() || band.length() > 16)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a level to publish.");
        String wanted = band.strip().toUpperCase(Locale.ROOT);
        var waiting = db
                .query(
                        "select id,level from echo_lessons where language_code=? and review_status in ('DRAFT','UNPUBLISHED') "
                                + "and id not in (select a.lesson_id from echo_audio_lessons a) order by sort_order,version",
                        (rs, row) -> new String[] {rs.getString("id"), rs.getString(LEVEL)},
                        languageCode)
                .stream()
                .filter(row -> bandOf(row[1]).equals(wanted))
                .map(row -> row[0])
                .toList();
        if (waiting.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Nothing in " + wanted + " is waiting to be published.");
        List<String> titles = new ArrayList<>();
        for (String id : waiting) titles.add(echo.publish(teacherId, id).title());
        return new LevelPublished(wanted, titles.size(), titles);
    }

    /**
     * Saves the lessons in a lesson file as drafts. The file is one lesson, a list of lessons, or {"lessons": [...]},
     * in the same shape as the files in echo/catalog/. Every problem is listed at once, in plain words, and nothing is
     * saved unless the whole file is fine.
     */
    @Transactional
    public LessonImport importLessonFile(String teacherId, String content) {
        List<JsonNode> lessons = lessonsIn(content);
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < lessons.size(); i++) {
            JsonNode lesson = lessons.get(i);
            String title = text(lesson, TITLE);
            String name = "Lesson " + (i + 1) + (title == null ? "" : " (“" + title + "”)");
            problemsOf(lesson).forEach(problem -> problems.add(name + ": " + problem));
        }
        if (!problems.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Nothing was saved. Fix these and try again:\n" + String.join("\n", problems));

        List<String> titles = new ArrayList<>();
        for (int i = 0; i < lessons.size(); i++) {
            try {
                var saved = echo.saveDraft(teacherId, draftOf(lessons.get(i)));
                echo.saveStory(saved.id(), storyOf(lessons.get(i)));
                titles.add(saved.title());
            } catch (ResponseStatusException ex) {
                throw new ResponseStatusException(
                        ex.getStatusCode(), "Nothing was saved. Lesson " + (i + 1) + ": " + ex.getReason());
            }
        }
        return new LessonImport(titles.size(), titles);
    }

    private List<JsonNode> lessonsIn(String content) {
        if (content == null || content.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The file is empty.");
        if (content.length() > MAX_FILE_CHARS)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "The file is too big. Split it into files of at most " + MAX_LESSONS_PER_FILE + " lessons.");
        JsonNode root;
        try {
            root = json.readTree(content);
        } catch (RuntimeException _) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "This is not a lesson file. It must be JSON, like the files in backend/src/main/resources/echo/catalog/.");
        }
        List<JsonNode> lessons = new ArrayList<>();
        JsonNode list = root.isObject() && root.has("lessons") ? root.get("lessons") : root;
        if (list.isArray()) list.forEach(lessons::add);
        else if (list.isObject()) lessons.add(list);
        if (lessons.isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The file has no lessons in it.");
        if (lessons.size() > MAX_LESSONS_PER_FILE)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "One file can hold at most " + MAX_LESSONS_PER_FILE + " lessons.");
        return lessons;
    }

    /** Plain-word problems with one lesson; an empty list means it can be saved. */
    public static List<String> problemsOf(JsonNode lesson) {
        if (lesson == null || !lesson.isObject())
            return List.of("is not a lesson (expected { \"title\": …, \"exercises\": [ … ] }).");
        List<String> problems = new ArrayList<>();
        String language = text(lesson, "languageCode");
        if (language == null)
            problems.add("languageCode is missing (\"da\" Danish, \"de\" German, \"pl\" Polish, \"es\" Spanish).");
        else if (!EchoService.COURSE_LANGUAGES.contains(language))
            problems.add("languageCode must be \"da\", \"de\", \"pl\" or \"es\", not \"" + language + "\".");
        need(lesson, TITLE, 240, problems);
        need(lesson, LEVEL, 32, problems);
        String level = text(lesson, LEVEL);
        if (level != null && !level.matches("(?i)\\s*(A0|A1|A2|B1|B2|C1|C2|PD1|PD2|PD3)\\b.*"))
            problems.add(
                    "level should start with the level, for example \"A2 · everyday life\" or \"PD3 · exam readiness\".");
        need(lesson, "topic", 120, problems);
        need(lesson, "objective", 500, problems);
        need(lesson, "explanation", 3000, problems);
        problems.addAll(storyProblems(lesson.get("story")));
        JsonNode exercises = lesson.get("exercises");
        if (exercises == null || !exercises.isArray() || exercises.isEmpty()) {
            problems.add("needs at least one exercise.");
            return problems;
        }
        if (exercises.size() > 20) problems.add("has " + exercises.size() + " exercises; the most is 20.");
        for (int i = 0; i < exercises.size(); i++)
            problems.addAll(exerciseProblems(exercises.get(i), "exercise " + (i + 1)));
        return problems;
    }

    private static List<String> exerciseProblems(JsonNode exercise, String where) {
        String type = text(exercise, "taskType");
        if (type == null || !List.of(SELECT, TEXT, TRANSFER).contains(type))
            return List.of(where
                    + " needs a taskType: SELECT (choose one), TEXT (type the answer) or TRANSFER (own writing).");
        List<String> problems = new ArrayList<>();
        if (text(exercise, "prompt") == null) problems.add(where + " has no prompt (the question).");
        if (TRANSFER.equals(type)) return problems;
        String answer = text(exercise, "expectedAnswer");
        if (answer == null) problems.add(where + " has no expectedAnswer (the correct answer).");
        if (!SELECT.equals(type)) return problems;
        JsonNode options = exercise.get(OPTIONS);
        if (options == null || !options.isArray() || options.size() < 2)
            problems.add(where + " is a choice, so it needs at least two options.");
        else if (answer != null && options.valueStream().noneMatch(option -> answer.equals(text(option, "key"))))
            problems.add(where + ": the expectedAnswer \"" + answer + "\" is not one of the option keys.");
        return problems;
    }

    /** The story episode is optional; when it is there, it needs a title, the text and its English translation. */
    private static List<String> storyProblems(JsonNode story) {
        if (story == null || story.isNull()) return List.of();
        if (!story.isObject())
            return List.of("story must look like { \"title\": …, \"text\": …, \"translation\": … }.");
        List<String> problems = new ArrayList<>();
        if (text(story, TITLE) == null) problems.add("story has no title.");
        else if (text(story, TITLE).length() > EchoService.LessonStory.MAX_TITLE)
            problems.add("story title is longer than " + EchoService.LessonStory.MAX_TITLE + " characters.");
        for (String field : List.of("text", "translation")) {
            String value = text(story, field);
            if (value == null) problems.add("story has no " + field + ".");
            else if (value.length() > EchoService.LessonStory.MAX_TEXT)
                problems.add("story " + field + " is longer than " + EchoService.LessonStory.MAX_TEXT + " characters.");
        }
        return problems;
    }

    private static EchoService.LessonStory storyOf(JsonNode lesson) {
        JsonNode story = lesson.get("story");
        if (story == null || !story.isObject()) return null;
        return EchoService.LessonStory.of(text(story, TITLE), text(story, "text"), text(story, "translation"));
    }

    private static LessonDraft draftOf(JsonNode lesson) {
        String language = text(lesson, "languageCode");
        String topic = text(lesson, "topic");
        String skillKey = text(lesson, "skillKey");
        if (skillKey == null)
            skillKey = switch (language) {
                        case "de" -> "german.";
                        case "pl" -> "polish.";
                        case "es" -> "spanish.";
                        default -> "danish.";
                    }
                    + slug(topic);
        String source = text(lesson, "sourceReference");
        if (source == null)
            source = "Lesson file uploaded by the owner on " + LocalDate.now(ZoneId.of("Europe/Copenhagen")) + ".";
        List<ExerciseDraft> exercises = new ArrayList<>();
        for (JsonNode exercise : lesson.get("exercises")) exercises.add(exerciseOf(exercise));
        JsonNode order = lesson.get("sortOrder");
        Integer sortOrder = order != null && order.canConvertToInt() && order.asInt() > 0 ? order.asInt() : null;
        return new LessonDraft(
                null,
                language,
                text(lesson, TITLE),
                text(lesson, LEVEL),
                topic,
                text(lesson, "objective"),
                text(lesson, "explanation"),
                source,
                skillKey,
                sortOrder,
                exercises,
                null);
    }

    private static ExerciseDraft exerciseOf(JsonNode exercise) {
        String type = text(exercise, "taskType");
        List<ExerciseOption> options = null;
        JsonNode optionNodes = exercise.get(OPTIONS);
        if (optionNodes != null && optionNodes.isArray())
            options = optionNodes
                    .valueStream()
                    .map(option -> new ExerciseOption(text(option, "key"), text(option, "text")))
                    .toList();
        List<String> accepted = null;
        JsonNode acceptedNodes = exercise.get("acceptedAnswers");
        if (TEXT.equals(type) && acceptedNodes != null && acceptedNodes.isArray()) {
            accepted = acceptedNodes
                    .valueStream()
                    .map(JsonNode::asString)
                    .filter(answer -> !answer.isBlank())
                    .map(String::strip)
                    .toList();
            if (accepted.isEmpty()) accepted = null;
        }
        return new ExerciseDraft(
                type,
                text(exercise, "prompt"),
                TRANSFER.equals(type) ? null : text(exercise, "expectedAnswer"),
                accepted,
                text(exercise, "feedbackCorrect"),
                text(exercise, "feedbackIncorrect"),
                options);
    }

    private static void need(JsonNode lesson, String field, int max, List<String> problems) {
        String value = text(lesson, field);
        if (value == null) problems.add(field + " is missing.");
        else if (value.length() > max)
            problems.add(field + " is too long (" + value.length() + " characters; the most is " + max + ").");
    }

    private static String text(JsonNode node, String field) {
        if (node == null
                || !node.isObject()
                || !node.has(field)
                || node.get(field).isNull()) return null;
        String value = node.get(field).asString();
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String slug(String topic) {
        if (topic == null) return "lesson";
        String slug = java.text.Normalizer.normalize(topic, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-", "")
                .replaceAll("-$", "");
        if (slug.isEmpty()) return "lesson";
        return slug.length() > 80 ? slug.substring(0, 80) : slug;
    }

    public record LevelPublished(String band, int published, List<String> titles) {}

    public record LessonImport(int saved, List<String> titles) {}
}

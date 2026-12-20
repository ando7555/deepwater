package com.deepwater.echo;

import com.deepwater.echo.StoryTranslator.Chunk;
import com.deepwater.echo.StoryTranslator.Draft;
import com.deepwater.echo.StoryTranslator.Retell;
import com.deepwater.platform.story.Story;
import com.deepwater.platform.story.StoryService;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Story lessons: a story shown in the language being learned (big) with the original under it (small), 3-5 key chunks
 * that become phrase cards, a "retell" drill (past, future, third person) and a link to the matching exam practice.
 *
 * <p>One pattern for every language: languages and ready stories are data in {@code resources/echo/stories.json};
 * nothing in the code names a language. A person's own story needs the hosted model; ready stories always work.
 */
@Service
public class StoryLessonService {
    public static final int MIN_CHUNKS = 3;
    public static final int MAX_CHUNKS = 5;
    private static final int MAX_TEXT = 3000;
    private static final int MAX_PHRASE = 80;
    private static final Logger log = LoggerFactory.getLogger(StoryLessonService.class);

    public record ExamHint(String examId, String label) {}

    public record Language(String code, String name, ExamHint exam) {}

    public record ReadyStory(
            String id, String title, String original, String lifeEvent, Map<String, Version> versions) {}

    public record Version(String text, List<Chunk> chunks, Retell retell, String note) {}

    /** What the screen shows. {@code target} is null when no lesson could be made; {@code notice} then says why. */
    public record StoryLesson(
            String language,
            String languageName,
            String title,
            String target,
            String original,
            List<Chunk> chunks,
            Retell retell,
            String note,
            ExamHint exam,
            String source,
            String notice) {}

    public record ReadyStorySummary(String id, String title, String original) {}

    public record Catalog(
            List<Language> languages, List<ReadyStorySummary> ready, boolean aiAvailable, String sharesWith) {}

    /** Ask for a lesson from a ready story ({@code readyId}) or one of the person's own stories ({@code storyId}). */
    public record LessonRequest(String language, String readyId, String storyId, Boolean useAi) {}

    private record Data(List<Language> languages, List<ReadyStory> stories) {}

    private final Data data;
    private final StoryService stories;
    private final StoryTranslator translator;
    private final EchoCardService cards;

    public StoryLessonService(
            ObjectMapper json, StoryService stories, StoryTranslator translator, EchoCardService cards) {
        this.stories = stories;
        this.translator = translator;
        this.cards = cards;
        try (InputStream in = new ClassPathResource("echo/stories.json").getInputStream()) {
            this.data = json.readValue(in, Data.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Catalog catalog() {
        return new Catalog(
                data.languages(),
                data.stories().stream()
                        .map(s -> new ReadyStorySummary(s.id(), s.title(), s.original()))
                        .toList(),
                translator.available(),
                translator.sharesWith());
    }

    public List<Language> languages() {
        return data.languages();
    }

    public StoryLesson lesson(String accountId, LessonRequest request) {
        Language language = language(request.language());
        if (request.readyId() != null && !request.readyId().isBlank()) {
            ReadyStory ready = data.stories().stream()
                    .filter(s -> s.id().equals(request.readyId()))
                    .findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found."));
            Version version = ready.versions().get(language.code());
            if (version == null)
                throw new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "This story is not in " + language.name() + " yet.");
            return new StoryLesson(
                    language.code(),
                    language.name(),
                    ready.title(),
                    version.text(),
                    ready.original(),
                    version.chunks(),
                    version.retell(),
                    version.note(),
                    language.exam(),
                    "READY",
                    null);
        }
        if (request.storyId() == null || request.storyId().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick a story.");
        Story story = stories.story(accountId, request.storyId());
        String title = "Your story";
        if (!Boolean.TRUE.equals(request.useAi()) || !translator.available())
            return empty(
                    language,
                    title,
                    story.text(),
                    translator.available()
                            ? "Switch on AI to turn your own story into a lesson, or pick a ready story."
                            : "Turning your own story into a lesson needs the AI model, which is not switched on here. Pick a ready story.");
        try {
            Draft draft = translator.translate(story.text(), language.name());
            StoryLesson lesson = checked(language, title, story.text(), draft);
            if (lesson != null) return lesson;
        } catch (RuntimeException failed) {
            log.warn("Story lesson model failed: {}", failed.toString());
        }
        return empty(
                language,
                title,
                story.text(),
                "The AI model did not give a usable lesson. Try again, or pick a ready story.");
    }

    /** Saves the chosen chunks as phrase cards in that language's deck (Leitner box 1, due now). */
    public List<EchoCardService.EchoCard> saveChunks(String accountId, String languageCode, List<Chunk> chunks) {
        Language language = language(languageCode);
        if (chunks == null || chunks.isEmpty() || chunks.size() > MAX_CHUNKS)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick 1–" + MAX_CHUNKS + " chunks.");
        return cards.saveToDeck(
                accountId,
                language.code(),
                chunks.stream()
                        .map(c -> new EchoCardService.CardInput(c.phrase(), c.meaning()))
                        .toList());
    }

    /** Clips and checks what the model wrote; null when it is not a usable lesson. */
    static StoryLesson checked(Language language, String title, String original, Draft draft) {
        String target = clip(draft.text(), MAX_TEXT);
        if (target == null) return null;
        List<Chunk> chunks = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (Chunk chunk : draft.chunks() == null ? List.<Chunk>of() : draft.chunks()) {
            String phrase = clip(chunk.phrase(), MAX_PHRASE);
            String meaning = clip(chunk.meaning(), MAX_PHRASE);
            if (phrase == null || meaning == null || seen.putIfAbsent(phrase.toLowerCase(), true) != null) continue;
            chunks.add(new Chunk(phrase, meaning));
            if (chunks.size() == MAX_CHUNKS) break;
        }
        if (chunks.size() < MIN_CHUNKS) return null;
        Retell retell = draft.retell() == null ? new Retell(null, null, null) : draft.retell();
        return new StoryLesson(
                language.code(),
                language.name(),
                title,
                target,
                original,
                List.copyOf(chunks),
                new Retell(
                        clip(retell.past(), MAX_TEXT),
                        clip(retell.future(), MAX_TEXT),
                        clip(retell.thirdPerson(), MAX_TEXT)),
                null,
                language.exam(),
                "AI",
                null);
    }

    private static StoryLesson empty(Language language, String title, String original, String notice) {
        return new StoryLesson(
                language.code(),
                language.name(),
                title,
                null,
                original,
                List.of(),
                new Retell(null, null, null),
                null,
                language.exam(),
                "NONE",
                notice);
    }

    private Language language(String code) {
        return data.languages().stream()
                .filter(l -> l.code().equals(code))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Choose one of: "
                                + String.join(
                                        ", ",
                                        data.languages().stream()
                                                .map(Language::name)
                                                .toList()) + "."));
    }

    private static String clip(String text, int max) {
        if (text == null) return null;
        String clean = text.strip();
        if (clean.isEmpty()) return null;
        return clean.length() <= max ? clean : clean.substring(0, max);
    }
}

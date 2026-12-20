package com.deepwater.tools;

import static com.deepwater.tools.ToolArgs.optional;
import static com.deepwater.tools.ToolArgs.prop;
import static com.deepwater.tools.ToolArgs.schema;
import static com.deepwater.tools.ToolArgs.text;

import com.deepwater.echo.StoryLessonService;
import com.deepwater.platform.story.StoryService;
import com.deepwater.tools.DeepwaterTools.Tool;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * "Your story" for AI callers (Ask AI and MCP). It lives in {@code tools} because tools already uses Echo; a provider
 * inside Echo would make a cycle. Every tool runs as the signed-in person: it reads and writes only
 * their own stories. A story told through a tool is shared with no product; the person switches products on in the
 * app. tell_story reads the story with the rule reader only; story_to_lesson for the person's own story uses the
 * story-lesson model, as the app does when the person switches AI on.
 */
@Component
class StoryToolProvider implements ToolProvider {
    private final List<Tool> tools;

    StoryToolProvider(StoryService stories, StoryLessonService lessons) {
        var language = Map.of(
                "type",
                "string",
                "enum",
                lessons.languages().stream()
                        .map(StoryLessonService.Language::code)
                        .toList(),
                "description",
                "The language to learn, as a code.");
        this.tools = List.of(
                new Tool(
                        "tell_story",
                        "Tell your story",
                        "Saves a short story the person told (20-2000 characters) and returns what Deepwater reads in it "
                                + "(traits, profession, life event, occasion, style words). Use it only when the person asks to "
                                + "save their story. It is shared with no product until the person switches one on in the app.",
                        schema(
                                Map.of(
                                        "text", prop("string", "The person's story, in their own words."),
                                        "sourceLanguage",
                                                prop("string", "Two-letter code of the story's language, e.g. en.")),
                                List.of("text")),
                        false,
                        (account, args) -> stories.create(
                                account,
                                new StoryService.StoryInput(
                                        text(args, "text"), optional(args, "sourceLanguage"), false, null))),
                new Tool(
                        "story_to_lesson",
                        "Story to language lesson",
                        "An Echo story lesson: the story in the language being learned, 3-5 key chunks with meanings, and "
                                + "retellings in past, future and third person. Pass readyId for a ready story ("
                                + String.join(
                                        ", ",
                                        lessons.catalog().ready().stream()
                                                .map(StoryLessonService.ReadyStorySummary::id)
                                                .toList())
                                + ") or storyId for one of the person's own stories (needs the AI model).",
                        schema(
                                Map.of(
                                        "language", language,
                                        "readyId", prop("string", "Id of a ready story."),
                                        "storyId", prop("string", "Id of one of the person's own stories.")),
                                List.of("language")),
                        true,
                        (account, args) -> lessons.lesson(
                                account,
                                new StoryLessonService.LessonRequest(
                                        text(args, "language"),
                                        optional(args, "readyId"),
                                        optional(args, "storyId"),
                                        true))),
                new Tool(
                        "my_story_signals",
                        "My story signals",
                        "The person's own stories, newest first: what Deepwater read in each (signals) and which products "
                                + "the person shares it with (consents).",
                        schema(Map.of(), List.of()),
                        true,
                        (account, args) -> Map.of(
                                "stories",
                                stories.mine(account).stream()
                                        .map(s -> Map.of(
                                                "id", s.id(),
                                                "createdAt", s.createdAt().toString(),
                                                "signals", s.signals(),
                                                "consents", s.consents()))
                                        .toList())));
    }

    @Override
    public List<Tool> tools() {
        return tools;
    }
}

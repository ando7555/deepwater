package com.deepwater.echo;

import com.deepwater.platform.security.SignedInAccount;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Echo story lessons: the languages and ready stories, a lesson from a story, and its chunks as phrase cards. */
@RestController
@RequestMapping("/api/v1/echo/story-lessons")
public class EchoStoryController {
    private final StoryLessonService lessons;

    public EchoStoryController(StoryLessonService lessons) {
        this.lessons = lessons;
    }

    public record SaveChunks(String language, List<StoryTranslator.Chunk> chunks) {}

    @GetMapping
    StoryLessonService.Catalog catalog() {
        return lessons.catalog();
    }

    @PostMapping
    StoryLessonService.StoryLesson lesson(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody StoryLessonService.LessonRequest request) {
        return lessons.lesson(me.id(), request);
    }

    @PostMapping("/cards")
    List<EchoCardService.EchoCard> cards(@AuthenticationPrincipal SignedInAccount me, @RequestBody SaveChunks body) {
        return lessons.saveChunks(me.id(), body.language(), body.chunks());
    }
}

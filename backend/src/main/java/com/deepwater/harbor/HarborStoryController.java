package com.deepwater.harbor;

import com.deepwater.platform.security.SignedInAccount;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Suggestions from a story the person shares with Harbor. 204 when there is nothing to suggest. */
@RestController
@RequestMapping("/api/v1/harbor/story")
public class HarborStoryController {
    private final HarborStories stories;

    public HarborStoryController(HarborStories stories) {
        this.stories = stories;
    }

    @GetMapping
    ResponseEntity<HarborStories.Suggestion> suggestion(@AuthenticationPrincipal SignedInAccount me) {
        var suggestion = stories.suggestion(me.id());
        return suggestion == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(suggestion);
    }

    @PostMapping("/accept")
    TalentProfile accept(@AuthenticationPrincipal SignedInAccount me, @RequestBody HarborStories.Accept accept) {
        return stories.accept(me.id(), accept);
    }

    @DeleteMapping("/{storyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void dismiss(@AuthenticationPrincipal SignedInAccount me, @PathVariable String storyId) {
        stories.dismiss(me.id(), storyId);
    }
}

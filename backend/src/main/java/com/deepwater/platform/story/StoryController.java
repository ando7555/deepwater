package com.deepwater.platform.story;

import com.deepwater.platform.security.SignedInAccount;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** "Your story": the person's own stories and who may use them. Every call needs a session token. */
@RestController
@RequestMapping("/api/v1/stories")
public class StoryController {
    private final StoryService stories;

    public StoryController(StoryService stories) {
        this.stories = stories;
    }

    @GetMapping
    List<Story> mine(@AuthenticationPrincipal SignedInAccount me) {
        return stories.mine(me.id());
    }

    @GetMapping("/reader")
    StoryService.ReaderStatus reader() {
        return stories.reader();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Story tell(@AuthenticationPrincipal SignedInAccount me, @RequestBody StoryService.StoryInput input) {
        return stories.create(me.id(), input);
    }

    @PutMapping("/{id}/consent")
    Story consent(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody StoryConsents consents) {
        return stories.updateConsent(me.id(), id, consents);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        stories.delete(me.id(), id);
    }
}

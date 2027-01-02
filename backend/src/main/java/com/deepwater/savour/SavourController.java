package com.deepwater.savour;

import com.deepwater.platform.security.SignedInAccount;
import com.deepwater.savour.Savour.Closet;
import com.deepwater.savour.Savour.Feedback;
import com.deepwater.savour.Savour.Item;
import com.deepwater.savour.Savour.ItemInput;
import com.deepwater.savour.Savour.LookRequest;
import com.deepwater.savour.Savour.LookResult;
import com.deepwater.savour.Savour.Preferences;
import com.deepwater.savour.Savour.SavedLook;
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

/** Deepwater's AI fashion product: wardrobe, taste, looks for an occasion, saved looks. Needs a Deepwater session. */
@RestController
@RequestMapping("/api/v1/savour")
public class SavourController {
    private final SavourService fashion;
    private final SavourStories stories;

    public SavourController(SavourService fashion, SavourStories stories) {
        this.fashion = fashion;
        this.stories = stories;
    }

    /** One look for the occasion in a story the person shares with Savour; 204 when there is none. */
    @GetMapping("/story-look")
    org.springframework.http.ResponseEntity<SavourStories.StoryLook> storyLook(
            @AuthenticationPrincipal SignedInAccount me) {
        var look = stories.look(me.id());
        return look == null
                ? org.springframework.http.ResponseEntity.noContent().build()
                : org.springframework.http.ResponseEntity.ok(look);
    }

    @GetMapping
    Closet closet(@AuthenticationPrincipal SignedInAccount me) {
        return fashion.closet(me.id());
    }

    @PutMapping("/preferences")
    Preferences preferences(@AuthenticationPrincipal SignedInAccount me, @RequestBody Preferences body) {
        return fashion.savePreferences(me.id(), body);
    }

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    Item addItem(@AuthenticationPrincipal SignedInAccount me, @RequestBody ItemInput body) {
        return fashion.addItem(me.id(), body);
    }

    @DeleteMapping("/items/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteItem(@AuthenticationPrincipal SignedInAccount me, @PathVariable String itemId) {
        fashion.deleteItem(me.id(), itemId);
    }

    @PostMapping("/looks")
    LookResult looks(@AuthenticationPrincipal SignedInAccount me, @RequestBody LookRequest body) {
        return fashion.looks(me.id(), body);
    }

    @PostMapping("/looks/feedback")
    List<SavedLook> feedback(@AuthenticationPrincipal SignedInAccount me, @RequestBody Feedback body) {
        return fashion.feedback(me.id(), body);
    }

    @DeleteMapping("/looks/{lookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteLook(@AuthenticationPrincipal SignedInAccount me, @PathVariable String lookId) {
        fashion.deleteLook(me.id(), lookId);
    }
}

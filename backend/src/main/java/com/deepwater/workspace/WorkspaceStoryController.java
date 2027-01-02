package com.deepwater.workspace;

import com.deepwater.platform.security.SignedInAccount;
import com.deepwater.platform.story.StoryService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The owner's Story pulse: anonymous aggregate counts, and proposals made from the top themes. */
@RestController
@RequestMapping("/api/v1/workspace/story-pulse")
public class WorkspaceStoryController {
    private final WorkspaceStoryPulse pulse;

    public WorkspaceStoryController(WorkspaceStoryPulse pulse) {
        this.pulse = pulse;
    }

    @GetMapping
    @PreAuthorize("hasRole('OWNER')")
    StoryService.Pulse pulse(@AuthenticationPrincipal SignedInAccount me) {
        return pulse.pulse(me.id());
    }

    @PostMapping("/proposals")
    @PreAuthorize("hasRole('OWNER')")
    WorkspaceStoryPulse.Proposed propose(@AuthenticationPrincipal SignedInAccount me) {
        return pulse.propose(me.id());
    }
}

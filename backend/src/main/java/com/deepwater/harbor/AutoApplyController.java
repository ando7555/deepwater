package com.deepwater.harbor;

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

/**
 * Harbor auto-apply for the person: draft applications for the best matches, edit, approve or skip each one, and
 * see what the sending agent did. The agent itself reads and reports through the MCP tools in harbor_apply_queue / harbor_apply_report.
 */
@RestController
@RequestMapping("/api/v1/harbor/auto-apply")
public class AutoApplyController {
    private final AutoApplyService autoApply;
    private final HiringAssistantService assistant;

    public AutoApplyController(AutoApplyService autoApply, HiringAssistantService assistant) {
        this.autoApply = autoApply;
        this.assistant = assistant;
    }

    /** The hiring assistant's standing rules: match level, countries, search words, drafts per run. */
    @GetMapping("/rules")
    HiringAssistantService.Rules rules(@AuthenticationPrincipal SignedInAccount me) {
        return assistant.rules(me.id());
    }

    @PutMapping("/rules")
    HiringAssistantService.Rules saveRules(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody HiringAssistantService.Rules body) {
        return assistant.saveRules(me.id(), body);
    }

    /** Starts finding every role that fits the saved rules and drafting for each; drafts appear as they are written. */
    @PostMapping("/run")
    HiringAssistantService.RunStatus run(@AuthenticationPrincipal SignedInAccount me) {
        return assistant.start(me.id());
    }

    @GetMapping("/run")
    HiringAssistantService.RunStatus runStatus(@AuthenticationPrincipal SignedInAccount me) {
        return assistant.status(me.id());
    }

    /** Approves several drafts at once, each bound to the letter the person was shown. */
    @PostMapping("/approve")
    HiringAssistantService.BatchResult approveAll(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody List<HiringAssistantService.Shown> body) {
        return assistant.approveAll(me.id(), body);
    }

    @GetMapping
    Overview list(@AuthenticationPrincipal SignedInAccount me) {
        return new Overview(autoApply.writer(), autoApply.list(me.id()));
    }

    @PostMapping("/prepare")
    List<AutoApplyService.Draft> prepare(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody(required = false) PrepareRequest body) {
        PrepareRequest request = body == null ? new PrepareRequest(null, null, null) : body;
        return autoApply.prepare(me.id(), request.minScore(), request.max(), request.country());
    }

    @PutMapping("/{id}")
    AutoApplyService.Draft edit(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody LetterRequest body) {
        return autoApply.edit(me.id(), id, body.coverLetter());
    }

    @PostMapping("/{id}/approve")
    AutoApplyService.Draft approve(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @RequestBody LetterRequest body) {
        return autoApply.approve(me.id(), id, body.coverLetter());
    }

    @PostMapping("/{id}/skip")
    AutoApplyService.Draft skip(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        return autoApply.skip(me.id(), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal SignedInAccount me, @PathVariable String id) {
        autoApply.remove(me.id(), id);
    }

    record Overview(String writtenBy, List<AutoApplyService.Draft> drafts) {}

    record PrepareRequest(Integer minScore, Integer max, String country) {}

    record LetterRequest(String coverLetter) {}
}

package com.deepwater.assistant;

import com.deepwater.platform.security.SignedInAccount;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Ask Deepwater over HTTP. POST a run (the chat so far, last message from the person) and read the answer as a
 * server-sent event stream of AG-UI events. Same sign-in as the rest of the app.
 */
@RestController
@RequestMapping("/api/v1/assistant")
class AssistantController {
    private static final long TIMEOUT_MS = 180_000;
    private final AssistantService assistant;
    private final AssistantConsent consent;

    AssistantController(AssistantService assistant, AssistantConsent consent) {
        this.assistant = assistant;
        this.consent = consent;
    }

    @GetMapping
    StatusView status(@AuthenticationPrincipal SignedInAccount me) {
        AssistantService.Status status = assistant.status();
        String sharedWith = assistant.sharesDataWith();
        return new StatusView(
                status.enabled(),
                status.model(),
                status.tools(),
                status.suggestions(),
                status.maxMessageChars(),
                sharedWith,
                consent.given(me.id(), sharedWith));
    }

    /** The person ticks "send my questions and my Deepwater data to ..." once; stored per account. */
    @PutMapping("/consent")
    Consent giveConsent(@AuthenticationPrincipal SignedInAccount me) {
        String account = me.id();
        String sharedWith = assistant.sharesDataWith();
        if (sharedWith != null) consent.grant(account, sharedWith);
        return new Consent(true);
    }

    @DeleteMapping("/consent")
    ResponseEntity<Void> withdrawConsent(@AuthenticationPrincipal SignedInAccount me) {
        consent.withdraw(me.id());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/runs", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter run(@AuthenticationPrincipal SignedInAccount me, @RequestBody RunInput body) {
        String account = me.id();
        String sharedWith = assistant.sharesDataWith();
        if (!consent.given(account, sharedWith))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Ask Deepwater needs your permission first: your questions and your Deepwater data go to "
                            + sharedWith + " to answer them.");
        RunInput input = body == null ? new RunInput(null, null) : body;
        List<AssistantService.ChatMessage> messages = input.messages();
        assistant.validate(account, messages);
        String threadId = input.threadId() == null || input.threadId().isBlank()
                ? java.util.UUID.randomUUID().toString()
                : input.threadId();
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        // The answer streams from another thread: it carries the caller's security context and log ids along, so
        // tool calls run as this person and their log lines keep the request id.
        Runnable answer = () -> {
            try {
                assistant.run(account, threadId, messages, event -> {
                    try {
                        emitter.send(SseEmitter.event().data(event, MediaType.APPLICATION_JSON));
                    } catch (IOException ex) {
                        throw new java.io.UncheckedIOException(ex);
                    }
                });
            } catch (RuntimeException _) {
                // The person closed the page mid-answer; nothing left to send to.
            } finally {
                emitter.complete();
            }
        };
        Thread.startVirtualThread(withCallerContext(answer));
        return emitter;
    }

    /** A cut-down AG-UI RunAgentInput: the thread id and the messages so far. */
    record RunInput(String threadId, List<AssistantService.ChatMessage> messages) {}

    private static Runnable withCallerContext(Runnable task) {
        var logIds = org.slf4j.MDC.getCopyOfContextMap();
        Runnable withLogIds = () -> {
            if (logIds != null) org.slf4j.MDC.setContextMap(logIds);
            try {
                task.run();
            } finally {
                org.slf4j.MDC.clear();
            }
        };
        return new org.springframework.security.concurrent.DelegatingSecurityContextRunnable(withLogIds);
    }

    /** What the chat panel needs: on/off, model, tools, starter questions, and the person's consent to share data. */
    record StatusView(
            boolean enabled,
            String model,
            List<AssistantService.ToolTitle> tools,
            List<String> suggestions,
            int maxMessageChars,
            String sharesDataWith,
            boolean consentGiven) {}

    record Consent(boolean consentGiven) {}
}

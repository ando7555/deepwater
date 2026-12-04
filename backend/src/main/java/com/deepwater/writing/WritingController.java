package com.deepwater.writing;

import com.deepwater.platform.security.SignedInAccount;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

/** Handwritten writing practice: tasks, handing in photos, the learner's results and the teacher's check queue. */
@RestController
@RequestMapping("/api/v1/writing")
public class WritingController {
    private static final String AUTH = "Authorization";
    private final WritingTasks tasks;
    private final WritingService writing;

    public WritingController(WritingTasks tasks, WritingService writing) {
        this.tasks = tasks;
        this.writing = writing;
    }

    @GetMapping("/tasks")
    TaskList tasks(@RequestParam String language) {
        return new TaskList(
                tasks.forLanguage(language),
                writing.aiCheck(),
                writing.aiSharesWith() == null ? "" : writing.aiSharesWith());
    }

    /**
     * Multipart field "pages": 1-3 photos of the handwritten page(s), in order. Field "aiConsent" = true is the
     * learner's permission to send the photos to the AI company for the first check; missing means teacher only.
     */
    @PostMapping(value = "/tasks/{taskId}/submissions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    WritingService.Submission submit(
            @AuthenticationPrincipal SignedInAccount me,
            @PathVariable String taskId,
            @RequestPart("pages") List<MultipartFile> files,
            @RequestParam(value = "aiConsent", required = false) Boolean aiConsent)
            throws IOException {
        String account = me.id();
        List<byte[]> pages = new ArrayList<>();
        for (MultipartFile file : files == null ? List.<MultipartFile>of() : files) pages.add(file.getBytes());
        return writing.submit(account, taskId, pages, Boolean.TRUE.equals(aiConsent));
    }

    @GetMapping("/submissions")
    List<WritingService.Submission> mine(@AuthenticationPrincipal SignedInAccount me) {
        return writing.mine(me.id());
    }

    @GetMapping("/submissions/{id}/pages/{position}")
    ResponseEntity<byte[]> page(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String id, @PathVariable int position) {
        String account = me.id();
        boolean teacher = me.has(SignedInAccount.Role.TEACHER);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.noStore())
                .body(writing.page(account, teacher, id, position));
    }

    @GetMapping("/review")
    @PreAuthorize("hasRole('TEACHER')")
    List<WritingService.Submission> queue() {
        return writing.queue();
    }

    @PutMapping("/review/{id}")
    @PreAuthorize("hasRole('TEACHER')")
    WritingService.Submission verify(
            @AuthenticationPrincipal SignedInAccount me,
            @PathVariable String id,
            @RequestBody WritingService.Verification check) {
        return writing.verify(me.id(), id, check);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> tooBig(MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ProblemDetail.forStatusAndDetail(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "The photos are too big together. Use smaller photos (at most 16 MB in total)."));
    }

    /** The writing tasks for one language and whether (and with whom) the AI first check runs. */
    record TaskList(List<WritingTasks.Task> tasks, boolean aiCheck, String aiSharesWith) {}
}

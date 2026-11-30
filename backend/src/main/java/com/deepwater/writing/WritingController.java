package com.deepwater.writing;

import com.deepwater.platform.PlatformService;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Handwritten writing practice: tasks, handing in photos, the learner's results and the teacher's check queue. */
@RestController
@RequestMapping("/api/v1/writing")
public class WritingController {
    private static final String AUTH = "Authorization";
    private final PlatformService platform;
    private final WritingTasks tasks;
    private final WritingService writing;

    public WritingController(PlatformService platform, WritingTasks tasks, WritingService writing) {
        this.platform = platform; this.tasks = tasks; this.writing = writing;
    }

    @GetMapping("/tasks")
    Map<String, Object> tasks(@RequestHeader(value = AUTH, required = false) String auth, @RequestParam String language) {
        platform.requireAccount(auth);
        return Map.of("tasks", tasks.forLanguage(language), "aiCheck", writing.aiCheck(),
                "aiSharesWith", writing.aiSharesWith() == null ? "" : writing.aiSharesWith());
    }

    /** Multipart field "pages": 1-3 photos of the handwritten page(s), in order. */
    @PostMapping(value = "/tasks/{taskId}/submissions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    WritingService.Submission submit(@RequestHeader(value = AUTH, required = false) String auth, @PathVariable String taskId,
                                     @RequestPart("pages") List<MultipartFile> files) throws IOException {
        String account = platform.requireAccount(auth);
        List<byte[]> pages = new ArrayList<>();
        for (MultipartFile file : files == null ? List.<MultipartFile>of() : files) pages.add(file.getBytes());
        return writing.submit(account, taskId, pages);
    }

    @GetMapping("/submissions")
    List<WritingService.Submission> mine(@RequestHeader(value = AUTH, required = false) String auth) {
        return writing.mine(platform.requireAccount(auth));
    }

    @GetMapping("/submissions/{id}/pages/{position}")
    ResponseEntity<byte[]> page(@RequestHeader(value = AUTH, required = false) String auth, @PathVariable String id, @PathVariable int position) {
        String account = platform.requireAccount(auth);
        boolean teacher = "TEACHER".equals(platform.role(account));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                .body(writing.page(account, teacher, id, position));
    }

    @GetMapping("/review")
    List<WritingService.Submission> queue(@RequestHeader(value = AUTH, required = false) String auth) {
        platform.requireTeacher(auth);
        return writing.queue();
    }

    @PutMapping("/review/{id}")
    WritingService.Submission verify(@RequestHeader(value = AUTH, required = false) String auth, @PathVariable String id,
                                     @RequestBody WritingService.Verification check) {
        return writing.verify(platform.requireTeacher(auth), id, check);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ProblemDetail> problem(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(ProblemDetail.forStatusAndDetail(ex.getStatusCode(), ex.getReason()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> tooBig(MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.PAYLOAD_TOO_LARGE, "The photos are too big together. Use smaller photos (at most 16 MB in total)."));
    }
}

package com.deepwater.exam;

import com.deepwater.platform.security.SignedInAccount;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The practice exams (polish-b1, danish-pd3, german-b1): the tasks (without answers), marking an attempt, and the
 * learner's past attempts at that exam. An unknown exam id is a 404.
 */
@RestController
@RequestMapping("/api/v1/exam/{examId}")
public class ExamController {
    private static final String AUTHORIZATION = "Authorization";
    private final ExamContent content;
    private final ExamService exams;

    public ExamController(ExamContent content, ExamService exams) {
        this.content = content;
        this.exams = exams;
    }

    @GetMapping
    ExamView exam(@PathVariable String examId) {
        return new ExamView(content.publicExam(examId), exams.passPercent(), exams.aiExaminer());
    }

    @PostMapping("/attempts")
    ExamService.Result submit(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String examId, @RequestBody Submission body) {
        return exams.submit(
                me.id(),
                examId,
                body == null ? null : body.answers(),
                body != null && Boolean.TRUE.equals(body.aiConsent()));
    }

    @GetMapping("/attempts")
    List<ExamService.AttemptSummary> history(@AuthenticationPrincipal SignedInAccount me, @PathVariable String examId) {
        return exams.history(me.id(), examId);
    }

    @GetMapping("/attempts/{id}")
    ExamService.Result attempt(
            @AuthenticationPrincipal SignedInAccount me, @PathVariable String examId, @PathVariable String id) {
        return exams.attempt(me.id(), examId, id);
    }

    /**
     * answers maps an item id to the chosen option index (as text) or to the written or spoken answer.
     * aiConsent must be true for the AI examiner to see the answers; missing or false means the fixed rubric.
     */
    record Submission(Map<String, String> answers, Boolean aiConsent) {}

    /** One practice exam without its answers, the pass mark, and whether an AI examiner marks writing and speaking. */
    record ExamView(ExamContent.PublicExam exam, int passPercent, boolean aiExaminer) {}
}

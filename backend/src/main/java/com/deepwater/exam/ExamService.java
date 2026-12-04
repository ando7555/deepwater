package com.deepwater.exam;

import com.fasterxml.jackson.annotation.JsonAlias;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Marks a practice exam attempt (Polish B1 or Danish PD3). Closed parts (listening, grammar, reading) are
 * marked against the answer key; writing and speaking go to the {@link WritingAssessor}. Every part must
 * reach the pass mark for the learner to look ready for the exam's level. The result is an estimate for
 * practice, never an official grade.
 */
@Service
public class ExamService {
    private static final Logger LOG = LoggerFactory.getLogger(ExamService.class);
    private static final int MAX_ANSWER = 4000;
    private static final List<String> LEVELS = List.of("A1", "A2", "B1", "B2", "C1");
    private final ExamContent content;
    private final WritingAssessor assessor;
    private final WritingAssessor rules = new RuleWritingAssessor();
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final int passPercent;

    public ExamService(
            ExamContent content,
            WritingAssessor assessor,
            JdbcTemplate db,
            ObjectMapper json,
            @Value("${deepwater.exam.pass-percent:60}") int passPercent) {
        this.content = content;
        this.assessor = assessor;
        this.db = db;
        this.json = json;
        this.passPercent = Math.clamp(passPercent, 1, 100);
    }

    public boolean aiExaminer() {
        return !(assessor instanceof RuleWritingAssessor);
    }

    public int passPercent() {
        return passPercent;
    }

    /** Marks with the AI examiner when there is one. Only for callers that already have the learner's permission. */
    public Result submit(String accountId, String examId, Map<String, String> answers) {
        return submit(accountId, examId, answers, true);
    }

    /**
     * Marks an attempt. {@code aiConsent} is the learner's explicit permission to send their writing and speaking
     * to the AI examiner (a third-party AI, App Store guideline 5.1.2(i)). Without it, the fixed rubric marks them.
     */
    public Result submit(String accountId, String examId, Map<String, String> answers, boolean aiConsent) {
        Map<String, String> given = answers == null ? Map.of() : answers;
        for (String value : given.values())
            if (value != null && value.length() > MAX_ANSWER)
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Keep each answer under " + MAX_ANSWER + " characters.");
        ExamContent.Exam exam = content.exam(examId);
        List<WritingAssessor.OpenAnswer> open = openAnswers(exam, given);
        WritingAssessor.Review review = aiConsent ? review(exam.target(), open) : rules.review(exam.target(), open);

        List<PartResult> parts = new ArrayList<>();
        for (ExamContent.Part part : exam.parts())
            parts.add(part.closed() ? closedPart(part, given) : openPart(part, review));
        boolean ready = parts.stream().allMatch(PartResult::passed);
        int average = (int) Math.round(
                parts.stream().mapToInt(PartResult::percent).average().orElse(0));
        String level = levelEstimate(exam.level(), parts, average);
        List<String> weak =
                parts.stream().filter(p -> !p.passed()).map(PartResult::english).toList();
        String verdict = ready
                ? "You look ready for " + exam.shortName() + ": every part reached " + passPercent
                        + "%. This is a practice estimate, not an official result."
                : "Not ready for " + exam.shortName() + " yet. Work on: " + String.join(", ", weak)
                        + ". Each part needs " + passPercent + "% or more.";
        Result result = new Result(
                UUID.randomUUID().toString(),
                exam.id(),
                Instant.now(),
                parts,
                average,
                passPercent,
                ready,
                exam.level(),
                level,
                review.overallLevel(),
                review.overallSummary(),
                verdict,
                review.markedBy());
        db.update(
                "insert into exam_attempts(id,account_id,exam_id,eligible,level_estimate,average_percent,result) values(?,?,?,?,?,?,?)",
                result.id(),
                accountId,
                exam.id(),
                ready,
                level,
                average,
                json.writeValueAsString(result));
        return result;
    }

    /** The learner's last 20 attempts at one exam, newest first. */
    public List<AttemptSummary> history(String accountId, String examId) {
        content.exam(examId);
        return db.query(
                "select id, created_at, eligible, level_estimate, average_percent from exam_attempts where account_id=? "
                        + "and exam_id=? order by created_at desc limit 20",
                (rs, row) -> new AttemptSummary(
                        rs.getString("id"),
                        instant(rs.getTimestamp("created_at")),
                        rs.getBoolean("eligible"),
                        rs.getString("level_estimate"),
                        rs.getInt("average_percent")),
                accountId,
                examId);
    }

    public Result attempt(String accountId, String examId, String id) {
        List<String> rows = db.queryForList(
                "select result from exam_attempts where account_id=? and exam_id=? and id=?",
                String.class,
                accountId,
                examId,
                id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attempt not found.");
        return json.readValue(rows.getFirst(), Result.class);
    }

    /** The writing and speaking answers, the ones an examiner marks. */
    private static List<WritingAssessor.OpenAnswer> openAnswers(ExamContent.Exam exam, Map<String, String> given) {
        List<WritingAssessor.OpenAnswer> open = new ArrayList<>();
        for (ExamContent.Part part : exam.parts())
            if (!part.closed())
                for (ExamContent.Item item : part.items())
                    open.add(new WritingAssessor.OpenAnswer(
                            item.id(),
                            part.kind(),
                            item.prompt(),
                            item.minWords(),
                            item.maxWords(),
                            item.topicWords(),
                            given.getOrDefault(item.id(), "")));
        return open;
    }

    private WritingAssessor.Review review(WritingAssessor.Target target, List<WritingAssessor.OpenAnswer> open) {
        WritingAssessor.Review primary;
        try {
            primary = assessor.review(target, open);
        } catch (RuntimeException ex) {
            LOG.warn("AI examiner unavailable, marking with the fixed rubric: {}", ex.getMessage());
            return rules.review(target, open);
        }
        // Anything the AI did not mark is marked by the rules, so every answer gets a mark.
        List<WritingAssessor.OpenAnswer> missing = open.stream()
                .filter(a -> !primary.items().containsKey(a.itemId()))
                .toList();
        if (missing.isEmpty()) return primary;
        Map<String, WritingAssessor.ItemAssessment> items = new LinkedHashMap<>(primary.items());
        items.putAll(rules.review(target, missing).items());
        return new WritingAssessor.Review(items, primary.overallLevel(), primary.overallSummary(), primary.markedBy());
    }

    private PartResult closedPart(ExamContent.Part part, Map<String, String> given) {
        List<ItemResult> items = new ArrayList<>();
        int correct = 0;
        for (ExamContent.Item item : part.items()) {
            Integer chosen = choice(given.get(item.id()));
            boolean right = chosen != null && chosen.equals(item.answer());
            if (right) correct++;
            items.add(new ItemResult(item.id(), right ? 100 : 0, chosen, item.answer(), null));
        }
        int percent = (int) Math.round(100.0 * correct / part.items().size());
        return new PartResult(part.id(), part.name(), part.english(), percent, percent >= passPercent, items);
    }

    private PartResult openPart(ExamContent.Part part, WritingAssessor.Review review) {
        List<ItemResult> items = part.items().stream()
                .map(item -> {
                    WritingAssessor.ItemAssessment a = review.items().get(item.id());
                    return new ItemResult(item.id(), a == null ? 0 : a.score(), null, null, a);
                })
                .toList();
        int percent = (int)
                Math.round(items.stream().mapToInt(ItemResult::score).average().orElse(0));
        return new PartResult(part.id(), part.name(), part.english(), percent, percent >= passPercent, items);
    }

    /**
     * For a B1 exam: B1+ (every part passed and a strong average), B1, A2 (close to the pass mark) or A1-A2.
     * A B2 exam gives B2+, B2, B1 or A2-B1 the same way.
     */
    private String levelEstimate(String target, List<PartResult> parts, int average) {
        boolean allPass = parts.stream().allMatch(PartResult::passed);
        int index = Math.max(2, LEVELS.indexOf(target));
        if (allPass && average >= 85) return target + "+";
        if (allPass) return target;
        if (average >= passPercent - 20) return LEVELS.get(index - 1);
        return LEVELS.get(index - 2) + "-" + LEVELS.get(index - 1);
    }

    private static Integer choice(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Integer.valueOf(value.strip());
        } catch (NumberFormatException _) {
            return null;
        }
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    /** ready: every part reached the pass mark for targetLevel. Attempts saved before Danish was added call it readyForB1. */
    public record Result(
            String id,
            String examId,
            Instant createdAt,
            List<PartResult> parts,
            int averagePercent,
            int passPercent,
            @JsonAlias("readyForB1") boolean ready,
            String targetLevel,
            String levelEstimate,
            String examinerLevel,
            String examinerSummary,
            String verdict,
            String markedBy) {}

    public record PartResult(
            String id, String name, String english, int percent, boolean passed, List<ItemResult> items) {}

    /** chosen and answer are option indexes for closed items; assessment is set for open items. */
    public record ItemResult(
            String id, int score, Integer chosen, Integer answer, WritingAssessor.ItemAssessment assessment) {}

    public record AttemptSummary(
            String id, Instant createdAt, boolean ready, String levelEstimate, int averagePercent) {}
}

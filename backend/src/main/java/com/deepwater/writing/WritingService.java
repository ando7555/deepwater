package com.deepwater.writing;

import com.deepwater.echo.GrammarLookup;
import com.deepwater.echo.GrammarSearch;
import com.deepwater.platform.PersonPhotoService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Handwritten writing practice. The learner hands in 1-3 photos of a page; the AI checks it like a teacher; the
 * teacher verifies (and may change) that check; only then does the learner see the result.
 */
@Service
public class WritingService {
    /** Marks that are about grammar or words; spelling, capitals and punctuation get no grammar point. */
    private static final java.util.Set<String> GRAMMAR_MARKS = java.util.Set.of("GRAMMAR", "WORD", "OTHER");

    private static final Logger log = LoggerFactory.getLogger(WritingService.class);
    static final int MAX_PAGES = 3;
    static final int MAX_PER_DAY = 10;
    static final int PAGE_SIDE = 2000;
    static final String WAITING = "WAITING_FOR_TEACHER";
    static final String VERIFIED = "VERIFIED";
    private static final String SELECT =
            "select s.id,s.account_id,s.task_id,s.status,s.ai_check,s.ai_note,s.final_check,s.created_at,s.verified_at,"
                    + "(select count(*) from writing_pages p where p.submission_id=s.id) as pages from writing_submissions s ";

    private final JdbcTemplate db;
    private final WritingTasks tasks;
    private final WritingChecker checker;
    private final ObjectMapper json;
    private final GrammarLookup grammar;

    public WritingService(
            JdbcTemplate db, WritingTasks tasks, WritingChecker checker, ObjectMapper json, GrammarLookup grammar) {
        this.grammar = grammar;
        this.db = db;
        this.tasks = tasks;
        this.checker = checker;
        this.json = json;
    }

    public boolean aiCheck() {
        return checker.available();
    }

    public String aiSharesWith() {
        return checker.sharesWith();
    }

    public Submission submit(String accountId, String taskId, List<byte[]> uploads) {
        WritingTasks.Task task = tasks.get(taskId);
        if (uploads == null || uploads.isEmpty()) throw bad("Add a photo of your handwritten text.");
        if (uploads.size() > MAX_PAGES) throw bad("Hand in at most " + MAX_PAGES + " photos.");
        Integer today = db.queryForObject(
                "select count(*) from writing_submissions where account_id=? and created_at>?",
                Integer.class,
                accountId,
                Timestamp.from(Instant.now().minus(1, ChronoUnit.DAYS)));
        if (today != null && today >= MAX_PER_DAY)
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "You can hand in " + MAX_PER_DAY + " texts a day. Try again tomorrow.");
        List<byte[]> pages = uploads.stream()
                .map(upload -> PersonPhotoService.reencode(upload, PAGE_SIDE))
                .toList();

        String aiCheck = null;
        String note = null;
        if (checker.available()) {
            try {
                aiCheck = json.writeValueAsString(checker.check(task, pages));
            } catch (RuntimeException ex) {
                log.warn("Handwriting AI check failed for task {}: {}", taskId, ex.toString());
                note = "The AI check did not work this time. Your teacher will check the text by hand.";
            }
        } else {
            note = "The AI check is not switched on. Your teacher will check the text by hand.";
        }
        String id = UUID.randomUUID().toString();
        db.update(
                "insert into writing_submissions(id,account_id,task_id,status,ai_check,ai_note) values(?,?,?,?,?,?)",
                id,
                accountId,
                taskId,
                WAITING,
                aiCheck,
                note);
        for (int i = 0; i < pages.size(); i++)
            db.update(
                    "insert into writing_pages(submission_id,account_id,position,bytes) values(?,?,?,?)",
                    id,
                    accountId,
                    i,
                    pages.get(i));
        return mine(accountId, id);
    }

    /** The learner's own hand-ins. The check is shown only after the teacher verified it. */
    public List<Submission> mine(String accountId) {
        return db.query(
                SELECT + "where s.account_id=? order by s.created_at desc limit 50",
                (rs, row) -> learnerView(row(rs)),
                accountId);
    }

    public Submission mine(String accountId, String id) {
        return db
                .query(SELECT + "where s.account_id=? and s.id=?", (rs, row) -> learnerView(row(rs)), accountId, id)
                .stream()
                .findFirst()
                .orElseThrow(WritingService::notFound);
    }

    /** Teacher: hand-ins waiting for verification first, then the latest verified ones. */
    public List<Submission> queue() {
        List<Submission> list = new ArrayList<>(db.query(
                SELECT + "where s.status=? order by s.created_at", (rs, row) -> teacherView(row(rs)), WAITING));
        list.addAll(db.query(
                SELECT + "where s.status=? order by s.verified_at desc limit 20",
                (rs, row) -> teacherView(row(rs)),
                VERIFIED));
        return list;
    }

    public byte[] page(String viewerId, boolean teacher, String id, int position) {
        var rows = teacher
                ? db.query(
                        "select bytes from writing_pages where submission_id=? and position=?",
                        (rs, row) -> rs.getBytes(1),
                        id,
                        position)
                : db.query(
                        "select bytes from writing_pages where submission_id=? and position=? and account_id=?",
                        (rs, row) -> rs.getBytes(1),
                        id,
                        position,
                        viewerId);
        if (rows.isEmpty()) throw notFound();
        return rows.getFirst();
    }

    /** The teacher confirms or changes the check. Words and deduction are recounted from the transcript. */
    public Submission verify(String teacherId, String id, Verification edited) {
        Row row = db.query(SELECT + "where s.id=?", (rs, n) -> row(rs), id).stream()
                .findFirst()
                .orElseThrow(WritingService::notFound);
        if (edited == null) throw bad("Send the checked text.");
        WritingTasks.Task task = tasks.get(row.taskId());
        String transcript = WritingRules.cut(edited.transcript(), 6000);
        int words = WritingRules.countWords(transcript);
        int penalty = WritingRules.penalty(words, task.minWords(), task.maxWords());
        WritingCheck.Criteria criteria = WritingRules.clamp(edited.criteria());
        Integer chosen = edited.scorePercent();
        int score = chosen != null && chosen >= 0 && chosen <= 100 ? chosen : WritingRules.score(criteria, penalty);
        List<WritingCheck.Mark> marks = edited.marks() == null
                ? List.of()
                : edited.marks().stream()
                        .filter(mark -> mark != null
                                && WritingRules.cut(mark.original(), 200) != null
                                && WritingRules.cut(mark.corrected(), 200) != null)
                        .limit(40)
                        .map(mark -> new WritingCheck.Mark(
                                WritingRules.cut(mark.original(), 200),
                                WritingRules.cut(mark.corrected(), 200),
                                WritingRules.markType(mark.type()),
                                WritingRules.cut(mark.explanation(), 200)))
                        .toList();
        List<String> missing = WritingRules.cutAll(edited.missingPoints(), 10, 200);
        String level = WritingRules.LEVELS.contains(edited.level()) ? edited.level() : null;
        WritingCheck verified = new WritingCheck(
                transcript == null ? "" : transcript,
                words,
                task.minWords(),
                task.maxWords(),
                penalty,
                marks,
                missing,
                criteria,
                score,
                level,
                WritingRules.cut(edited.comment(), 500),
                WritingRules.cut(edited.commentEnglish(), 500),
                WritingRules.cut(edited.legibility(), 300),
                "TEACHER");
        db.update(
                "update writing_submissions set status=?,final_check=?,verified_by=?,verified_at=current_timestamp where id=?",
                VERIFIED,
                json.writeValueAsString(verified),
                teacherId,
                id);
        db.update(
                "insert into audit_events(id,event_type,aggregate_id) values(?,?,?)",
                UUID.randomUUID().toString(),
                "WRITING_VERIFIED",
                id);
        return db.query(SELECT + "where s.id=?", (rs, n) -> teacherView(row(rs)), id)
                .getFirst();
    }

    private Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp verified = rs.getTimestamp("verified_at");
        return new Row(
                rs.getString("id"),
                rs.getString("account_id"),
                rs.getString("task_id"),
                rs.getString("status"),
                rs.getString("ai_check"),
                rs.getString("ai_note"),
                rs.getString("final_check"),
                rs.getTimestamp("created_at").toInstant(),
                verified == null ? null : verified.toInstant(),
                rs.getInt("pages"));
    }

    private Submission learnerView(Row row) {
        boolean done = VERIFIED.equals(row.status());
        WritingTasks.Task task = task(row.taskId());
        WritingCheck check = done ? read(row.finalCheck()) : null;
        return new Submission(
                row.id(),
                task,
                row.status(),
                row.createdAt(),
                row.verifiedAt(),
                row.pages(),
                check,
                null,
                done ? null : "Your teacher is checking it. You see the marks here when they are done.",
                null,
                grammarFor(task, check),
                List.of());
    }

    private Submission teacherView(Row row) {
        String learner =
                db.query("select name from accounts where id=?", (rs, n) -> rs.getString(1), row.accountId()).stream()
                        .findFirst()
                        .orElse("Learner");
        WritingTasks.Task task = task(row.taskId());
        WritingCheck check = read(row.finalCheck());
        WritingCheck aiCheck = read(row.aiCheck());
        return new Submission(
                row.id(),
                task,
                row.status(),
                row.createdAt(),
                row.verifiedAt(),
                row.pages(),
                check,
                aiCheck,
                row.aiNote(),
                learner,
                grammarFor(task, check),
                grammarFor(task, aiCheck));
    }

    /** One grammar hint per mark (null where none fits), so the screen can show "Grammar: … · Practise: …". */
    private List<GrammarSearch.Hint> grammarFor(WritingTasks.Task task, WritingCheck check) {
        if (task == null || check == null || check.marks() == null) return List.of();
        List<Integer> positions = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        for (int i = 0; i < check.marks().size(); i++) {
            WritingCheck.Mark mark = check.marks().get(i);
            if (mark.type() == null || !GRAMMAR_MARKS.contains(mark.type())) continue;
            positions.add(i);
            queries.add(GrammarSearch.markText(mark.original(), mark.corrected(), mark.explanation()));
        }
        List<GrammarSearch.Hint> found = grammar.hints(task.language(), queries);
        List<GrammarSearch.Hint> hints =
                new ArrayList<>(java.util.Collections.nCopies(check.marks().size(), null));
        for (int i = 0; i < positions.size(); i++) hints.set(positions.get(i), found.get(i));
        return hints;
    }

    private WritingTasks.Task task(String id) {
        try {
            return tasks.get(id);
        } catch (ResponseStatusException _) {
            return null;
        }
    }

    private WritingCheck read(String value) {
        return value == null ? null : json.readValue(value, WritingCheck.class);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Hand-in not found.");
    }

    private record Row(
            String id,
            String accountId,
            String taskId,
            String status,
            String aiCheck,
            String aiNote,
            String finalCheck,
            Instant createdAt,
            Instant verifiedAt,
            int pages) {}

    /** What the teacher sends: the (possibly changed) check. scorePercent null or -1 means "compute it". */
    public record Verification(
            String transcript,
            List<WritingCheck.Mark> marks,
            List<String> missingPoints,
            WritingCheck.Criteria criteria,
            Integer scorePercent,
            String level,
            String comment,
            String commentEnglish,
            String legibility) {}

    /**
     * check: the verified result (learner, teacher). aiCheck: the AI's first check (teacher only).
     * note: a plain-word status line. learner: the learner's name (teacher only).
     */
    public record Submission(
            String id,
            WritingTasks.Task task,
            String status,
            Instant createdAt,
            Instant verifiedAt,
            int pages,
            WritingCheck check,
            WritingCheck aiCheck,
            String note,
            String learner,
            List<GrammarSearch.Hint> grammar,
            List<GrammarSearch.Hint> aiGrammar) {}
}

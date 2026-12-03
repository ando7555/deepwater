package com.deepwater.harbor;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The person's own plan for moving to Denmark: which track applies (from the citizenship group on the talent
 * profile, or chosen here), a target move date, and where each step stands.
 *
 * <p>Each step's state is worked out, never guessed: DONE or SKIPPED when the person said so; WAITING while a step it
 * depends on is open; otherwise READY. The first READY step is the one to do next. A tracked job marked Offer
 * suggests ticking "Get a job offer", but nothing is ticked for the person.
 */
@Service
public class MovePlanService {
    private static final String TODO = "TODO";
    private static final String DONE = "DONE";
    private static final String SKIPPED = "SKIPPED";
    private static final String READY = "READY";
    static final Set<String> STATUSES = Set.of(TODO, "DOING", DONE, SKIPPED);
    private static final int NOTE_LIMIT = 500;

    private final JdbcTemplate db;
    private final MoveGuide guide;
    private final TalentProfileService profiles;
    private final ApplicationService applications;

    public MovePlanService(
            JdbcTemplate db, MoveGuide guide, TalentProfileService profiles, ApplicationService applications) {
        this.db = db;
        this.guide = guide;
        this.profiles = profiles;
        this.applications = applications;
    }

    public Plan plan(String accountId, LocalDate today) {
        Settings settings = settings(accountId);
        String citizenship = profiles.profile(accountId).citizenship();
        String track = settings.track() != null ? settings.track() : trackFor(citizenship);
        List<StepView> steps = track == null ? List.of() : steps(accountId, track);
        StepView next =
                steps.stream().filter(s -> READY.equals(s.state())).findFirst().orElse(null);
        long done = steps.stream().filter(s -> isClosed(s.state())).count();
        Long daysToMove = settings.moveDate() == null ? null : ChronoUnit.DAYS.between(today, settings.moveDate());
        long openBeforeMove = steps.stream()
                .filter(s -> s.phase().equals("before"))
                .filter(s -> !isClosed(s.state()))
                .count();
        MoveGuide.Guide g = guide.guide();
        return new Plan(
                g.country(),
                g.countryName(),
                g.checkedOn(),
                g.disclaimer(),
                g.phases(),
                citizenship,
                track,
                settings.track() != null,
                settings.moveDate(),
                daysToMove,
                openBeforeMove,
                steps.size(),
                (int) done,
                next == null ? null : next.id(),
                steps);
    }

    private List<StepView> steps(String accountId, String track) {
        Map<String, Saved> saved = savedSteps(accountId);
        boolean offer = applications.statusesByJob(accountId).containsValue("OFFER");
        List<MoveGuide.Step> trackSteps = guide.steps(track);
        Set<String> inTrack = new java.util.HashSet<>();
        trackSteps.forEach(s -> inTrack.add(s.id()));
        List<StepView> steps = new ArrayList<>();
        for (MoveGuide.Step step : trackSteps) {
            List<String> waitingOn = step.after().stream()
                    .filter(inTrack::contains)
                    .filter(id ->
                            saved.get(id) == null || !isClosed(saved.get(id).status()))
                    .map(id -> guide.step(id).title())
                    .toList();
            steps.add(view(step, saved.get(step.id()), waitingOn, offer));
        }
        return steps;
    }

    private static StepView view(MoveGuide.Step step, Saved own, List<String> waitingOn, boolean offer) {
        String status = own == null ? TODO : own.status();
        String state;
        if (isClosed(status)) state = status;
        else state = waitingOn.isEmpty() ? READY : "WAITING";
        String hint = "job".equals(step.id()) && offer && !DONE.equals(status)
                ? "You marked a job as Offer in your tracker. Tick this step when you have accepted it."
                : null;
        return new StepView(
                step.id(),
                step.phase(),
                step.title(),
                step.why(),
                step.how(),
                step.source(),
                step.app(),
                status,
                state,
                own == null ? null : own.note(),
                waitingOn,
                hint);
    }

    @Transactional
    public Plan update(String accountId, PlanInput input, LocalDate today) {
        String track = input.track() == null || input.track().isBlank() ? null : input.track();
        if (track != null && !Set.of(MoveGuide.EU, MoveGuide.NON_EU).contains(track))
            throw bad("Choose the EU/EEA/Swiss track or the work-permit track.");
        LocalDate moveDate = null;
        if (input.moveDate() != null && !input.moveDate().isBlank()) {
            try {
                moveDate = LocalDate.parse(input.moveDate());
            } catch (java.time.format.DateTimeParseException _) {
                throw bad("Give the move date as YYYY-MM-DD.");
            }
            if (moveDate.isBefore(today.minusYears(1)) || moveDate.isAfter(today.plusYears(5)))
                throw bad("Pick a move date within the next five years.");
        }
        java.sql.Date sqlDate = moveDate == null ? null : java.sql.Date.valueOf(moveDate);
        int updated = db.update(
                "update harbor_move_plans set track=?, move_date=?, updated_at=current_timestamp where account_id=?",
                track,
                sqlDate,
                accountId);
        if (updated == 0)
            db.update(
                    "insert into harbor_move_plans(account_id,country,track,move_date) values(?,?,?,?)",
                    accountId,
                    guide.guide().country(),
                    track,
                    sqlDate);
        return plan(accountId, today);
    }

    @Transactional
    public Plan updateStep(String accountId, String stepId, StepInput input, LocalDate today) {
        if (stepId == null || guide.step(stepId) == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such step.");
        String status = input.status() == null ? TODO : input.status();
        if (!STATUSES.contains(status)) throw bad("Unknown step status.");
        String note = input.note() == null || input.note().isBlank()
                ? null
                : input.note().strip();
        if (note != null && note.length() > NOTE_LIMIT) throw bad("Keep the note under " + NOTE_LIMIT + " characters.");
        // A missing note keeps the one already saved; an empty note clears it.
        int updated = input.note() == null
                ? db.update(
                        "update harbor_move_steps set status=?, updated_at=current_timestamp where account_id=? and step_id=?",
                        status,
                        accountId,
                        stepId)
                : db.update(
                        "update harbor_move_steps set status=?, note=?, updated_at=current_timestamp where account_id=? and step_id=?",
                        status,
                        note,
                        accountId,
                        stepId);
        if (updated == 0)
            db.update(
                    "insert into harbor_move_steps(account_id,step_id,status,note) values(?,?,?,?)",
                    accountId,
                    stepId,
                    status,
                    note);
        return plan(accountId, today);
    }

    /** EU/EEA and Swiss citizens share the free-movement track; "other" needs a permit; unknown asks the person. */
    static String trackFor(String citizenship) {
        return switch (WorkPermitRules.citizenship(citizenship)) {
            case EU_EEA, SWISS -> MoveGuide.EU;
            case OTHER -> MoveGuide.NON_EU;
            case UNKNOWN -> null;
        };
    }

    private static boolean isClosed(String status) {
        return DONE.equals(status) || SKIPPED.equals(status);
    }

    private Settings settings(String accountId) {
        List<Settings> rows = db.query(
                "select track, move_date from harbor_move_plans where account_id=?",
                (rs, row) -> new Settings(
                        rs.getString("track"),
                        rs.getDate("move_date") == null
                                ? null
                                : rs.getDate("move_date").toLocalDate()),
                accountId);
        return rows.isEmpty() ? new Settings(null, null) : rows.get(0);
    }

    private Map<String, Saved> savedSteps(String accountId) {
        Map<String, Saved> result = new HashMap<>();
        db.query(
                "select step_id, status, note from harbor_move_steps where account_id=?",
                rs -> {
                    result.put(rs.getString(1), new Saved(rs.getString(2), rs.getString(3)));
                },
                accountId);
        return result;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private record Settings(String track, LocalDate moveDate) {}

    private record Saved(String status, String note) {}

    public record PlanInput(String track, String moveDate) {}

    public record StepInput(String status, String note) {}

    /**
     * state: READY, WAITING, DONE or SKIPPED. waitingOn names the open steps this one depends on. hint is a nudge from
     * the person's own tracker, never an automatic tick.
     */
    public record StepView(
            String id,
            String phase,
            String title,
            String why,
            List<String> how,
            MoveGuide.Source source,
            String app,
            String status,
            String state,
            String note,
            List<String> waitingOn,
            String hint) {}

    /** track is null until the person picks one or sets a citizenship group on their talent profile. */
    public record Plan(
            String country,
            String countryName,
            String checkedOn,
            String disclaimer,
            List<MoveGuide.Phase> phases,
            String citizenship,
            String track,
            boolean trackChosen,
            LocalDate moveDate,
            Long daysToMove,
            long openBeforeMove,
            int total,
            int done,
            String nextStepId,
            List<StepView> steps) {}
}

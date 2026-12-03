package com.deepwater.amber;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Safe meeting: moving from a conversation to a first meeting, with a safety net the person controls.
 *
 * <ol>
 *   <li>Either person proposes a public place and a time; the other accepts or declines. A new proposal replaces the old one.</li>
 *   <li>Once accepted, each person can make a private <b>safety link</b> for one trusted contact (a friend, a sister). The link
 *       shows where and when, who they are meeting (first name, age, city) and whether the person has checked in safe.</li>
 *   <li>After the meeting the person taps "I'm home safe". If they have not by the time they chose, the link says so, so the
 *       trusted contact knows to call. Amber sends nothing itself: no SMS or email, the person shares the link.</li>
 * </ol>
 * The other person is told that a plan was shared with a trusted contact (never with whom). That openness is deliberate:
 * it is a quiet deterrent and nobody is watched in secret.
 */
@Service
public class AmberMeetings {
    static final int MAX_DAYS_AHEAD = 60;
    static final Duration DEFAULT_CHECK_IN = Duration.ofHours(3);
    static final Duration MAX_CHECK_IN = Duration.ofHours(12);
    /** A safety link stops working this long after the meeting starts. */
    static final Duration LINK_LIFETIME = Duration.ofHours(48);
    /** A meeting counts as the current one until this long after it started. */
    static final Duration CURRENT_AFTER_START = Duration.ofHours(12);

    static final int MIN_PLACE = 3;
    static final int MAX_PLACE = 120;
    private static final String PROPOSED = "PROPOSED";
    private static final String ACCEPTED = "ACCEPTED";
    private static final String NOT_FOUND = "This meeting plan is not available.";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate db;
    private final AmberService amber;
    private final AmberConnections connections;

    public AmberMeetings(JdbcTemplate db, AmberService amber, AmberConnections connections) {
        this.db = db;
        this.amber = amber;
        this.connections = connections;
    }

    /** The plan for this conversation that is still ahead (or started less than 12 hours ago), if any. */
    public Current current(String accountId, String connectionId) {
        connections.openConnection(accountId, connectionId);
        var rows = db.queryForList(
                "select id from amber_meetings where invitation_id=? and status in ('PROPOSED','ACCEPTED') and starts_at>? "
                        + "order by created_at desc limit 1",
                String.class,
                connectionId,
                Timestamp.from(Instant.now().minus(CURRENT_AFTER_START)));
        return new Current(rows.isEmpty() ? null : view(accountId, rows.getFirst()));
    }

    @Transactional
    public MeetingView propose(String accountId, String connectionId, String place, String startsAt) {
        connections.openConnection(accountId, connectionId);
        String cleanPlace = place == null ? "" : place.strip().replaceAll("\\s+", " ");
        if (cleanPlace.length() < MIN_PLACE || cleanPlace.length() > MAX_PLACE)
            throw AmberService.bad("Name a public place, between " + MIN_PLACE + " and " + MAX_PLACE
                    + " characters (for example a café and its street).");
        Instant when = instant(startsAt);
        Instant now = Instant.now();
        if (!when.isAfter(now)) throw AmberService.bad("Choose a time in the future.");
        if (when.isAfter(now.plus(Duration.ofDays(MAX_DAYS_AHEAD))))
            throw AmberService.bad("Choose a time within the next " + MAX_DAYS_AHEAD + " days.");
        db.update(
                "update amber_meetings set status='CANCELLED' where invitation_id=? and status in ('PROPOSED','ACCEPTED')",
                connectionId);
        String id = UUID.randomUUID().toString();
        db.update(
                "insert into amber_meetings(id,invitation_id,proposed_by,place,starts_at,status) values(?,?,?,?,?,'PROPOSED')",
                id,
                connectionId,
                accountId,
                cleanPlace,
                Timestamp.from(when));
        return view(accountId, id);
    }

    /** Only the person who did not propose can accept or decline, and only while the plan is still ahead. */
    @Transactional
    public MeetingView respond(String accountId, String meetingId, boolean accept) {
        Row m = mine(accountId, meetingId);
        if (m.proposedBy.equals(accountId) || !PROPOSED.equals(m.status) || !m.startsAt.isAfter(Instant.now()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This plan cannot be answered any more.");
        db.update("update amber_meetings set status=? where id=?", accept ? ACCEPTED : "DECLINED", meetingId);
        return view(accountId, meetingId);
    }

    @Transactional
    public MeetingView cancel(String accountId, String meetingId) {
        Row m = mine(accountId, meetingId);
        if (!PROPOSED.equals(m.status) && !ACCEPTED.equals(m.status))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This plan is already closed.");
        db.update("update amber_meetings set status='CANCELLED' where id=?", meetingId);
        return view(accountId, meetingId);
    }

    /**
     * Makes (or updates) this person's safety link for an accepted plan. {@code checkInBy} defaults to three hours after
     * the start and may be up to twelve hours after it.
     */
    @Transactional
    public MeetingView safetyLink(String accountId, String meetingId, String checkInBy) {
        Row m = mine(accountId, meetingId);
        if (!ACCEPTED.equals(m.status))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A safety link needs a plan you both accepted.");
        Instant by = checkInBy == null || checkInBy.isBlank() ? m.startsAt.plus(DEFAULT_CHECK_IN) : instant(checkInBy);
        if (by.isBefore(m.startsAt) || by.isAfter(m.startsAt.plus(MAX_CHECK_IN)))
            throw AmberService.bad("Choose a check-in time between the start of the meeting and 12 hours after it.");
        int updated = db.update(
                "update amber_safety_links set check_in_by=? where meeting_id=? and account_id=?",
                Timestamp.from(by),
                meetingId,
                accountId);
        if (updated == 0)
            db.update(
                    "insert into amber_safety_links(token,meeting_id,account_id,check_in_by) values(?,?,?,?)",
                    newToken(),
                    meetingId,
                    accountId,
                    Timestamp.from(by));
        return view(accountId, meetingId);
    }

    /** "I'm home safe". Works even if the conversation was closed or blocked since, because safety comes first. */
    @Transactional
    public MeetingView checkIn(String accountId, String meetingId) {
        int updated = db.update(
                "update amber_safety_links set checked_in_at=current_timestamp where meeting_id=? and account_id=?",
                meetingId,
                accountId);
        if (updated == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Make a safety link first.");
        return view(accountId, meetingId);
    }

    /**
     * What the trusted contact sees, without signing in. Only the token opens it, and it stops working 48 hours after the
     * meeting starts. Unknown and expired tokens look the same.
     */
    public TrustedView trusted(String token) {
        var rows = token == null || token.length() > 64
                ? List.<Map<String, Object>>of()
                : db.queryForList(
                        "select l.account_id, l.check_in_by, l.checked_in_at, m.place, m.starts_at, m.status, i.sender_id, i.recipient_id "
                                + "from amber_safety_links l join amber_meetings m on m.id=l.meeting_id join amber_invitations i on i.id=m.invitation_id where l.token=?",
                        token);
        if (rows.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This safety link does not exist or has expired.");
        var row = rows.getFirst();
        Instant startsAt = at(row.get("starts_at"));
        Instant now = Instant.now();
        if (now.isAfter(startsAt.plus(LINK_LIFETIME)))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This safety link does not exist or has expired.");
        String owner = (String) row.get("account_id");
        String other =
                owner.equals(row.get("sender_id")) ? (String) row.get("recipient_id") : (String) row.get("sender_id");
        AmberService.Card me = amber.cardOf(owner, false);
        AmberService.Card them = amber.cardOf(other, false);
        Instant checkInBy = at(row.get("check_in_by"));
        Instant checked = at(row.get("checked_in_at"));
        return new TrustedView(
                me == null ? "Your friend" : me.displayName(),
                them == null ? null : them.displayName(),
                them == null ? null : them.age(),
                them == null ? null : them.area(),
                (String) row.get("place"),
                startsAt,
                checkInBy,
                checked,
                trustedState((String) row.get("status"), checked != null, checkInBy, now));
    }

    /** CHECKED_IN, CANCELLED, LATE (the check-in time passed without a check-in) or WAITING. */
    static String trustedState(String meetingStatus, boolean checkedIn, Instant checkInBy, Instant now) {
        if (checkedIn) return "CHECKED_IN";
        if (!ACCEPTED.equals(meetingStatus)) return "CANCELLED";
        return now.isAfter(checkInBy) ? "LATE" : "WAITING";
    }

    // ---------------------------------------------------------------- helpers

    /** The meeting, if this person is in its conversation and it is still open between them. */
    private Row mine(String accountId, String meetingId) {
        var rows = db.query(
                "select id, invitation_id, proposed_by, place, starts_at, status from amber_meetings where id=?",
                (rs, n) -> new Row(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getTimestamp(5).toInstant(),
                        rs.getString(6)),
                meetingId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND);
        Row m = rows.getFirst();
        try {
            connections.openConnection(accountId, m.connectionId);
        } catch (ResponseStatusException _) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND);
        }
        return m;
    }

    private MeetingView view(String viewer, String meetingId) {
        var m = db.queryForMap(
                "select id, proposed_by, place, starts_at, status from amber_meetings where id=?", meetingId);
        var links = db.queryForList(
                "select account_id, token, check_in_by, checked_in_at from amber_safety_links where meeting_id=?",
                meetingId);
        SafetyLink mine = null;
        boolean otherShared = false;
        for (var link : links) {
            if (viewer.equals(link.get("account_id"))) {
                mine = new SafetyLink(
                        (String) link.get("token"), at(link.get("check_in_by")), at(link.get("checked_in_at")));
            } else otherShared = true;
        }
        return new MeetingView(
                (String) m.get("id"),
                (String) m.get("place"),
                at(m.get("starts_at")),
                (String) m.get("status"),
                viewer.equals(m.get("proposed_by")),
                mine,
                otherShared);
    }

    private static Instant instant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException | NullPointerException _) {
            throw AmberService.bad("Give the time as an ISO date and time, for example 2026-12-05T18:00:00Z.");
        }
    }

    /** Databases hand back timestamps as Timestamp (PostgreSQL) or OffsetDateTime (H2) in row maps. */
    private static Instant at(Object value) {
        return switch (value) {
            case null -> null;
            case Timestamp t -> t.toInstant();
            case java.time.OffsetDateTime o -> o.toInstant();
            case Instant i -> i;
            default -> throw new IllegalStateException("Unexpected time value: " + value.getClass());
        };
    }

    static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private record Row(
            String id, String connectionId, String proposedBy, String place, Instant startsAt, String status) {}

    public record Current(MeetingView meeting) {}

    /**
     * @param mySafetyLink      this viewer's own link for a trusted contact, or null
     * @param otherSharedPlan   the other person gave the plan to a trusted contact (never says who)
     */
    public record MeetingView(
            String id,
            String place,
            Instant startsAt,
            String status,
            boolean proposedByMe,
            SafetyLink mySafetyLink,
            boolean otherSharedPlan) {}

    public record SafetyLink(String token, Instant checkInBy, Instant checkedInAt) {}

    /** What a trusted contact sees: who their friend meets (first name, age, city), where, when, and the check-in state. */
    public record TrustedView(
            String friendName,
            String meetingName,
            Integer meetingAge,
            String meetingCity,
            String place,
            Instant startsAt,
            Instant checkInBy,
            Instant checkedInAt,
            String state) {}
}

package com.deepwater.platform;

import com.deepwater.platform.security.SignedInAccount;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PlatformService {
    private static final String SELECT_EMAIL = "select email from accounts where id=?";
    private static final String EMAIL = "email";
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();

    @Value("${deepwater.teacher.email:}")
    private String teacherEmail;

    @Value("${deepwater.workspace.owner-email:}")
    private String ownerEmail;

    private final LoginThrottle throttle;
    private final ApplicationEventPublisher events;

    public PlatformService(JdbcTemplate db, LoginThrottle throttle, ApplicationEventPublisher events) {
        this.db = db;
        this.throttle = throttle;
        this.events = events;
    }

    @Transactional
    public Session register(String name, String email, String password) {
        if (name == null
                || name.isBlank()
                || name.length() > 160
                || email == null
                || !email.matches("[^\\s@]++@(?:[^\\s@.]++\\.)++[^\\s@.]++")
                || email.length() > 320
                || password == null
                || password.length() < 12
                || password.length() > 72) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Enter a name, valid email, and password of 12 to 72 characters.");
        }
        String id = UUID.randomUUID().toString();
        try {
            db.update(
                    "insert into accounts(id,name,email,password_hash) values(?,?,?,?)",
                    id,
                    name.strip(),
                    email.strip().toLowerCase(),
                    passwords.encode(password));
        } catch (org.springframework.dao.DuplicateKeyException _) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered.");
        }
        events.publishEvent(new AccountRegistered("password"));
        return session(id, name.strip(), email.strip().toLowerCase());
    }

    @Transactional
    public Session login(String email, String password) {
        if (email == null || password == null) throw unauthorized();
        String normalizedEmail = email.strip().toLowerCase();
        if (throttle.isBlocked(normalizedEmail))
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts. Wait 15 minutes and try again.");
        var found = db.query(
                "select id,name,email,password_hash from accounts where email=?",
                (rs, row) -> new String[] {
                    rs.getString("id"), rs.getString("name"), rs.getString(EMAIL), rs.getString("password_hash")
                },
                normalizedEmail);
        if (found.isEmpty() || !passwords.matches(password, found.getFirst()[3])) {
            throttle.recordFailure(normalizedEmail);
            throw unauthorized();
        }
        throttle.recordSuccess(normalizedEmail);
        var account = found.getFirst();
        return session(account[0], account[1], account[2]);
    }

    /** Finds the account for a verified Google identity, linking it by email or creating it as needed. */
    @Transactional
    public String loginOrRegisterWithGoogle(String googleSub, String email, String name) {
        var bySub = db.queryForList("select id from accounts where google_sub=?", String.class, googleSub);
        if (!bySub.isEmpty()) return bySub.getFirst();
        String normalizedEmail = email.strip().toLowerCase();
        var byEmail = db.queryForList("select id from accounts where email=?", String.class, normalizedEmail);
        if (!byEmail.isEmpty()) {
            // Google has verified this email. If the existing password account never confirmed it, whoever set that
            // password may not own the address, so linking removes the password and signs out its sessions.
            String accountId = byEmail.getFirst();
            if (db.update(
                            "update accounts set google_sub=?, password_hash=null, email_verified=true where id=? and google_sub is null and email_verified=false",
                            googleSub,
                            accountId)
                    == 1) db.update("delete from user_sessions where account_id=?", accountId);
            else db.update("update accounts set google_sub=? where id=? and google_sub is null", googleSub, accountId);
            return byEmail.getFirst();
        }
        String displayName = name == null || name.isBlank()
                ? normalizedEmail.substring(0, normalizedEmail.indexOf('@'))
                : name.strip();
        if (displayName.length() > 160) displayName = displayName.substring(0, 160);
        String id = UUID.randomUUID().toString();
        db.update(
                "insert into accounts(id,name,email,google_sub,email_verified) values(?,?,?,?,true)",
                id,
                displayName,
                normalizedEmail,
                googleSub);
        events.publishEvent(new AccountRegistered("google"));
        return id;
    }

    /** A single-use code, valid for one minute, that the frontend exchanges for a session after the Google redirect. */
    public String issueLoginCode(String accountId) {
        db.update("delete from oauth_login_codes where expires_at<?", java.sql.Timestamp.from(Instant.now()));
        String code = UUID.randomUUID().toString();
        db.update(
                "insert into oauth_login_codes(code,account_id,expires_at) values(?,?,?)",
                code,
                accountId,
                java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
        return code;
    }

    @Transactional
    public Session redeemLoginCode(String code) {
        if (code == null) throw unauthorized();
        var accounts = db.queryForList(
                "select account_id from oauth_login_codes where code=? and expires_at>?",
                String.class,
                code,
                java.sql.Timestamp.from(Instant.now()));
        if (accounts.isEmpty() || db.update("delete from oauth_login_codes where code=?", code) != 1)
            throw unauthorized();
        var account = db.queryForMap("select id,name,email from accounts where id=?", accounts.getFirst());
        return session((String) account.get("id"), (String) account.get("name"), (String) account.get(EMAIL));
    }

    /**
     * Permanently deletes the signed-in account and its learning records. The person must retype their email.
     * Only a random account id stays behind, in the audit log, to record that the deletion happened.
     */
    @Transactional
    public void deleteAccount(String authorization, String confirmEmail) {
        String accountId = requireAccount(authorization);
        String email = db.queryForObject(SELECT_EMAIL, String.class, accountId);
        if (confirmEmail == null || !email.equalsIgnoreCase(confirmEmail.strip()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type your account email to confirm deletion.");
        if ("TEACHER".equals(role(accountId)))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The teacher account owns published lessons and cannot be deleted here.");
        db.update("update echo_lessons set created_by=null where created_by=?", accountId);
        db.update("update echo_lessons set approved_by=null where approved_by=?", accountId);
        // Amber: everything about this account, in both directions. Reports others filed about it stay for review.
        String meetings =
                "select m.id from amber_meetings m join amber_invitations i on i.id=m.invitation_id where i.sender_id=? or i.recipient_id=?";
        db.update("delete from amber_safety_links where meeting_id in (" + meetings + ")", accountId, accountId);
        db.update("delete from amber_meetings where id in (" + meetings + ")", accountId, accountId);
        db.update(
                "delete from amber_messages where invitation_id in (select id from amber_invitations where sender_id=? or recipient_id=?)",
                accountId,
                accountId);
        db.update("delete from amber_invitations where sender_id=? or recipient_id=?", accountId, accountId);
        db.update("delete from amber_decisions where account_id=? or target_account_id=?", accountId, accountId);
        db.update("delete from amber_blocks where blocker_id=? or blocked_id=?", accountId, accountId);
        db.update("delete from amber_reports where reporter_id=?", accountId);
        for (String table : new String[] {
            "amber_story_signals",
            "harbor_story_suggestions",
            "savour_story_hints",
            "story",
            "writing_pages",
            "writing_submissions",
            "assistant_consents",
            "amber_profiles",
            "exam_attempts",
            "savour_looks",
            "savour_items",
            "savour_preferences",
            "harbor_move_steps",
            "harbor_move_plans",
            "harbor_applications",
            "harbor_profiles",
            "person_photos",
            "person_languages",
            "person_profiles",
            "echo_cards",
            "echo_audio_attempts",
            "echo_attempts",
            "echo_skill_states",
            "echo_learner_profiles",
            "oauth_login_codes",
            "email_verification_tokens",
            "user_sessions"
        }) db.update("delete from " + table + " where account_id=?", accountId);
        db.update("delete from accounts where id=?", accountId);
        db.update(
                "insert into audit_events(id,event_type,aggregate_id) values(?,?,?)",
                UUID.randomUUID().toString(),
                "ACCOUNT_DELETED",
                accountId);
    }

    public String requireAccount(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) throw unauthorized();
        String token = authorization.substring(7).strip();
        var accounts = db.query(
                "select account_id from user_sessions where token=? and expires_at>?",
                (rs, row) -> rs.getString(1),
                token,
                java.sql.Timestamp.from(Instant.now()));
        if (accounts.isEmpty()) throw unauthorized();
        return accounts.getFirst();
    }

    /** Only the deployment-configured teacher account receives authoring access. */
    public String requireTeacher(String authorization) {
        String accountId = requireAccount(authorization);
        String email = db.queryForObject(SELECT_EMAIL, String.class, accountId);
        if (teacherEmail == null || teacherEmail.isBlank() || !email.equalsIgnoreCase(teacherEmail.strip()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Teacher access is not enabled for this account.");
        return accountId;
    }

    public String role(String accountId) {
        if (accountId == null || teacherEmail == null || teacherEmail.isBlank()) return "LEARNER";
        String email = db.queryForObject(SELECT_EMAIL, String.class, accountId);
        return email.equalsIgnoreCase(teacherEmail.strip()) ? "TEACHER" : "LEARNER";
    }

    /**
     * The account and roles behind an {@code Authorization: Bearer} header, or null when the header is missing or the
     * session is unknown or expired. Used once per request by the security filter.
     */
    public SignedInAccount signedInAccount(String authorization) {
        String accountId = accountIfAuthenticated(authorization);
        if (accountId == null) return null;
        var emails = db.queryForList(SELECT_EMAIL, String.class, accountId);
        if (emails.isEmpty()) return null;
        String email = emails.getFirst();
        var roles = java.util.EnumSet.of(SignedInAccount.Role.LEARNER);
        if (matches(teacherEmail, email)) roles.add(SignedInAccount.Role.TEACHER);
        if (matches(ownerEmail, email)) roles.add(SignedInAccount.Role.OWNER);
        return new SignedInAccount(accountId, roles);
    }

    private static boolean matches(String configured, String email) {
        return configured != null && !configured.isBlank() && email.equalsIgnoreCase(configured.strip());
    }

    /** Public lesson content can be browsed anonymously; a missing/invalid session maps to no learner. */
    public String accountIfAuthenticated(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return null;
        String token = authorization.substring(7).strip();
        return db
                .query(
                        "select account_id from user_sessions where token=? and expires_at>?",
                        (rs, row) -> rs.getString(1),
                        token,
                        java.sql.Timestamp.from(Instant.now()))
                .stream()
                .findFirst()
                .orElse(null);
    }

    private Session session(String id, String name, String email) {
        String token = UUID.randomUUID().toString();
        db.update(
                "insert into user_sessions(token,account_id,expires_at) values(?,?,?)",
                token,
                id,
                java.sql.Timestamp.from(Instant.now().plusSeconds(60L * 60 * 24 * 7)));
        Boolean verified = db.queryForObject("select email_verified from accounts where id=?", Boolean.class, id);
        return new Session(token, name, email, id, role(id), String.valueOf(Boolean.TRUE.equals(verified)));
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to continue.");
    }
}

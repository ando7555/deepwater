package com.deepwater.harbor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Harbor's AI hiring assistant: the person sets standing rules once (how good a match, which countries, which
 * words), and the assistant finds matching roles and drafts an application for each through
 * {@link AutoApplyService}. Approving is still the person's move: one by one, or a whole batch in one tap, where
 * each letter in the batch is approved only if it is still exactly the text the person was shown.
 */
@Service
public class HiringAssistantService {
    private static final Logger log = LoggerFactory.getLogger(HiringAssistantService.class);
    static final int DEFAULT_MIN_SCORE = 60;
    /** One run per person at a time; runs go on virtual threads because they mostly wait on the model. */
    private final ExecutorService runs = Executors.newVirtualThreadPerTaskExecutor();

    private final Map<String, RunStatus> status = new ConcurrentHashMap<>();
    private final JdbcTemplate db;
    private final AutoApplyService autoApply;

    public HiringAssistantService(JdbcTemplate db, AutoApplyService autoApply) {
        this.db = db;
        this.autoApply = autoApply;
    }

    public Rules rules(String accountId) {
        List<Rules> rows = db.query(
                "select min_score, countries, keywords, per_run, auto_approve from harbor_hiring_assistant where account_id=?",
                (rs, n) -> new Rules(
                        rs.getInt("min_score"),
                        split(rs.getString("countries")),
                        rs.getString("keywords"),
                        rs.getInt("per_run"),
                        rs.getBoolean("auto_approve")),
                accountId);
        return rows.isEmpty()
                ? new Rules(DEFAULT_MIN_SCORE, List.of(), "", AutoApplyService.MAX_DRAFTS_PER_RUN, false)
                : rows.getFirst();
    }

    @Transactional
    public Rules saveRules(String accountId, Rules input) {
        int minScore = input.minScore() == null ? DEFAULT_MIN_SCORE : input.minScore();
        if (minScore < 0 || minScore > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The match level is between 0 and 100.");
        int perRun = input.perRun() == null ? AutoApplyService.MAX_DRAFTS_PER_RUN : input.perRun();
        if (perRun < 1 || perRun > AutoApplyService.MAX_DRAFTS_PER_RUN)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Draft between 1 and 50 applications per run.");
        List<String> countries = countryCodes(input.countries());
        boolean autoApprove = Boolean.TRUE.equals(input.autoApprove());
        String keywords = input.keywords() == null ? "" : input.keywords().strip();
        if (keywords.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep the search words under 200 characters.");
        int updated = db.update(
                "update harbor_hiring_assistant set min_score=?, countries=?, keywords=?, per_run=?, auto_approve=?, updated_at=current_timestamp "
                        + "where account_id=?",
                minScore,
                String.join(",", countries),
                keywords,
                perRun,
                autoApprove,
                accountId);
        if (updated == 0)
            db.update(
                    "insert into harbor_hiring_assistant(account_id,min_score,countries,keywords,per_run,auto_approve) values(?,?,?,?,?,?)",
                    accountId,
                    minScore,
                    String.join(",", countries),
                    keywords,
                    perRun,
                    autoApprove);
        return rules(accountId);
    }

    /**
     * Starts finding every role that fits the saved rules (up to the per-run number) and drafting an application for
     * each new one, in the background: drafts appear in the list as they are written. Refused while a run is going.
     */
    public RunStatus start(String accountId) {
        Rules rules = rules(accountId);
        RunStatus running = new RunStatus(true, 0, null);
        if (status.putIfAbsent(accountId, running) != null
                && status.get(accountId).running())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The assistant is already finding roles.");
        status.put(accountId, running);
        runs.submit(() -> {
            try {
                int made = draft(accountId, rules).size();
                status.put(accountId, new RunStatus(false, made, null));
            } catch (ResponseStatusException refused) {
                status.put(accountId, new RunStatus(false, 0, refused.getReason()));
            } catch (RuntimeException failed) {
                log.warn("Hiring assistant run failed", failed);
                status.put(accountId, new RunStatus(false, 0, "The assistant stopped. Try again in a minute."));
            }
        });
        return running;
    }

    /** Where the person's last run stands. */
    public RunStatus status(String accountId) {
        return status.getOrDefault(accountId, new RunStatus(false, 0, null));
    }

    private List<AutoApplyService.Draft> draft(String accountId, Rules rules) {
        String country = rules.countries().isEmpty() ? null : String.join(",", rules.countries());
        String keywords = rules.keywords() == null || rules.keywords().isBlank() ? null : rules.keywords();
        List<AutoApplyService.Draft> drafts =
                autoApply.prepare(accountId, rules.minScore(), rules.perRun(), country, keywords);
        if (!Boolean.TRUE.equals(rules.autoApprove())) return drafts;
        // The person switched on auto-approve: every letter this run wrote for a role that fits the rules is approved
        // as written, so the sending agent may send it without a tap.
        List<AutoApplyService.Draft> approved = new ArrayList<>();
        for (AutoApplyService.Draft d : drafts) approved.add(autoApply.approve(accountId, d.id(), d.coverLetter()));
        return approved;
    }

    /**
     * Approves several drafts in one tap. Each one carries the letter the person was shown; a letter that changed
     * since, or a draft that cannot be approved any more, is left as it is and reported back instead.
     */
    public BatchResult approveAll(String accountId, List<Shown> shown) {
        if (shown == null || shown.isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick the applications to approve.");
        if (shown.size() > 50)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Approve at most 50 at a time.");
        List<String> approved = new ArrayList<>();
        List<String> leftOut = new ArrayList<>();
        for (Shown item : shown) {
            try {
                autoApply.approve(accountId, item.id(), item.coverLetter());
                approved.add(item.id());
            } catch (ResponseStatusException _) {
                leftOut.add(item.id());
            }
        }
        return new BatchResult(approved, leftOut);
    }

    private static List<String> countryCodes(List<String> codes) {
        List<String> countries = new ArrayList<>();
        for (String code : codes == null ? List.<String>of() : codes) {
            String clean = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
            if (!clean.matches("[A-Z]{2}"))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use two-letter country codes, like DK.");
            if (!countries.contains(clean)) countries.add(clean);
        }
        if (countries.size() > 10)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick at most 10 countries.");
        return countries;
    }

    private static List<String> split(String csv) {
        return csv == null || csv.isBlank() ? List.of() : Arrays.asList(csv.split(","));
    }

    public record Rules(
            Integer minScore, List<String> countries, String keywords, Integer perRun, Boolean autoApprove) {}

    public record Shown(String id, String coverLetter) {}

    /** running: a run is going; drafted: drafts the last finished run made; problem: why it stopped, if it did. */
    public record RunStatus(boolean running, int drafted, String problem) {}

    public record BatchResult(List<String> approved, List<String> leftOut) {}
}

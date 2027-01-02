package com.deepwater.tools;

import static com.deepwater.tools.ToolArgs.optional;
import static com.deepwater.tools.ToolArgs.prop;
import static com.deepwater.tools.ToolArgs.schema;
import static com.deepwater.tools.ToolArgs.text;

import com.deepwater.tools.DeepwaterTools.Tool;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Harbor auto-apply: the sending agent's two tools: read the applications the person approved, and report what happened to one. There
 * is no tool to draft, edit or approve: those are the person's moves in Harbor. Ask Deepwater never offers these,
 * so only an agent the person runs themselves (Claude Code with a browser, signed in with their own token) uses them.
 */
@Component
class HarborApplyTools implements ToolProvider {
    private static final String STRING = "string";
    private static final String OUTCOME = "outcome";
    private final List<Tool> tools;

    HarborApplyTools(com.deepwater.harbor.AutoApplyService autoApply) {
        this.tools = List.of(
                new Tool(
                        "harbor_apply_queue",
                        "Approved job applications to send",
                        "The job applications the person approved in Harbor and that are still unsent: each with the posting url "
                                + "and the exact cover letter, plus the applicant's name, email and CV file name, and the rules "
                                + "for sending. Send nothing that is not in this list.",
                        schema(Map.of(), List.of()),
                        true,
                        (account, args) -> autoApply.sendQueue(account)),
                new Tool(
                        "harbor_apply_report",
                        "Report on one approved application",
                        "Call after trying to send one application from harbor_apply_queue. outcome SENT once the employer's "
                                + "confirmation page shows (the job moves to APPLIED in the tracker), or NEEDS_YOU when you stopped "
                                + "(CAPTCHA, sign-in, a question you could not answer): say exactly what the person must do.",
                        schema(
                                Map.of(
                                        "id",
                                        prop(STRING, "The application id from harbor_apply_queue."),
                                        OUTCOME,
                                        Map.of("type", STRING, "enum", List.of("SENT", "NEEDS_YOU")),
                                        "note",
                                        prop(STRING, "What the confirmation page said, or why you stopped.")),
                                List.of("id", OUTCOME)),
                        false,
                        (account, args) -> autoApply.report(
                                account, text(args, "id"), text(args, OUTCOME), optional(args, "note"))));
    }

    @Override
    public List<Tool> tools() {
        return tools;
    }

    @Override
    public boolean offeredToAssistant() {
        return false;
    }
}

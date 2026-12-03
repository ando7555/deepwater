package com.deepwater.harbor;

import com.deepwater.platform.security.SignedInAccount;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Harbor's move planner: the person's step-by-step checklist for moving to Denmark. Needs a Deepwater session. */
@RestController
@RequestMapping("/api/v1/harbor/move")
public class MoveController {
    /** Days count in Danish time, because that is where the move happens. */
    private static final ZoneId DENMARK = ZoneId.of("Europe/Copenhagen");

    private final MovePlanService plans;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public MoveController(MovePlanService plans) {
        this(plans, Clock.system(DENMARK));
    }

    MoveController(MovePlanService plans, Clock clock) {
        this.plans = plans;
        this.clock = clock;
    }

    @GetMapping
    MovePlanService.Plan plan(@AuthenticationPrincipal SignedInAccount me) {
        return plans.plan(me.id(), today());
    }

    @PutMapping
    MovePlanService.Plan update(
            @AuthenticationPrincipal SignedInAccount me, @RequestBody MovePlanService.PlanInput body) {
        return plans.update(me.id(), body, today());
    }

    @PutMapping("/steps/{stepId}")
    MovePlanService.Plan step(
            @AuthenticationPrincipal SignedInAccount me,
            @PathVariable String stepId,
            @RequestBody MovePlanService.StepInput body) {
        return plans.updateStep(me.id(), stepId, body, today());
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(DENMARK));
    }
}

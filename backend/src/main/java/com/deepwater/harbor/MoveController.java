package com.deepwater.harbor;

import com.deepwater.platform.PlatformService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Harbor's move planner: the person's step-by-step checklist for moving to Denmark. Needs a Deepwater session. */
@RestController
@RequestMapping("/api/v1/harbor/move")
public class MoveController {
    /** Days count in Danish time, because that is where the move happens. */
    private static final ZoneId DENMARK = ZoneId.of("Europe/Copenhagen");
    private final PlatformService platform;
    private final MovePlanService plans;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public MoveController(PlatformService platform, MovePlanService plans) {
        this(platform, plans, Clock.system(DENMARK));
    }

    MoveController(PlatformService platform, MovePlanService plans, Clock clock) {
        this.platform = platform;
        this.plans = plans;
        this.clock = clock;
    }

    @GetMapping
    MovePlanService.Plan plan(@RequestHeader(value = "Authorization", required = false) String auth) {
        return plans.plan(platform.requireAccount(auth), today());
    }

    @PutMapping
    MovePlanService.Plan update(@RequestHeader(value = "Authorization", required = false) String auth,
                                @RequestBody MovePlanService.PlanInput body) {
        return plans.update(platform.requireAccount(auth), body, today());
    }

    @PutMapping("/steps/{stepId}")
    MovePlanService.Plan step(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable String stepId,
                              @RequestBody MovePlanService.StepInput body) {
        return plans.updateStep(platform.requireAccount(auth), stepId, body, today());
    }

    private LocalDate today() { return LocalDate.now(clock.withZone(DENMARK)); }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ProblemDetail> problem(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(ProblemDetail.forStatusAndDetail(ex.getStatusCode(), ex.getReason()));
    }
}

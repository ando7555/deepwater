package com.deepwater.workspace;

import java.util.Map;
import java.util.Set;

/**
 * Where a workspace task is. The allowed moves are written down once, here:
 * <pre>
 * PROPOSED ──approve(owner)──► APPROVED ──start──► IN_PROGRESS ──submit evidence──► IN_REVIEW ──accept(owner)──► DONE
 *    └──reject(owner)──► REJECTED    │                  ▲    ▲                            │
 *                                    │                  │    └─────send back(owner)───────┘
 *                     story autopilot (GitHub)          │
 *                                    ▼                  │
 *                                  SPEC ──spec ready──► SPEC_REVIEW ──approve spec(owner)─┘
 *                                    ▲                       │
 *                                    └──redo spec(owner)─────┘
 * </pre>
 * Editing an APPROVED task's text moves it back to PROPOSED, because the approval was for the old text. SPEC and
 * SPEC_REVIEW exist only for the story autopilot: an approved task becomes a GitHub issue, a GitHub Action writes and
 * grills the spec, and the owner approves the spec before any code is written (docs/specs/story-autopilot.md).
 */
public enum TaskStatus {
    PROPOSED,
    APPROVED,
    REJECTED,
    SPEC,
    SPEC_REVIEW,
    IN_PROGRESS,
    IN_REVIEW,
    DONE;

    private static final Map<TaskStatus, Set<TaskStatus>> NEXT = Map.of(
            PROPOSED, Set.of(APPROVED, REJECTED),
            APPROVED, Set.of(IN_PROGRESS, PROPOSED, SPEC),
            REJECTED, Set.of(),
            SPEC, Set.of(SPEC_REVIEW),
            SPEC_REVIEW, Set.of(IN_PROGRESS, SPEC),
            IN_PROGRESS, Set.of(IN_REVIEW),
            IN_REVIEW, Set.of(DONE, IN_PROGRESS),
            DONE, Set.of());

    public boolean canMoveTo(TaskStatus target) {
        return NEXT.get(this).contains(target);
    }
}

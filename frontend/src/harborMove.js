// Pure helpers for Harbor's move planner, kept apart from the screen so they can be tested without a browser.

export const STATE_LABEL = { READY: 'Ready to do', WAITING: 'Waiting', DONE: 'Done', SKIPPED: 'Skipped' };

/** The label for a step: "Working on it" when the person said so and nothing blocks it, else its worked-out state. */
export function stateLabel(step) {
  return step.status === 'DOING' && step.state === 'READY' ? 'Working on it' : STATE_LABEL[step.state];
}

/** Steps grouped under their phase, keeping the guide's order. Phases without steps are left out. */
export function groupByPhase(plan) {
  return plan.phases.map(phase => ({ ...phase, steps: plan.steps.filter(step => step.phase === phase.id) }))
    .filter(phase => phase.steps.length);
}

/** Whole percent of steps closed (done or skipped). */
export function percentDone(plan) {
  return plan.total ? Math.round((plan.done / plan.total) * 100) : 0;
}

/** One calm sentence about the move date, or null when there is none. */
export function countdownText(plan) {
  if (plan.daysToMove == null) return null;
  const days = plan.daysToMove;
  const open = plan.openBeforeMove;
  const left = open ? ` ${open} “before you move” step${open === 1 ? ' is' : 's are'} still open.` : ' Everything for before the move is done.';
  if (days > 1) return `${days} days until you move.${left}`;
  if (days === 1) return `You move tomorrow.${left}`;
  if (days === 0) return `You move today.${left}`;
  return `You moved ${-days} day${days === -1 ? '' : 's'} ago.`;
}

/** Short text for why a step cannot start yet. */
export function waitingText(step) {
  if (step.state !== 'WAITING' || !step.waitingOn.length) return null;
  return `First: ${step.waitingOn.join(', ')}`;
}

/*
 * Rules for Harbor's "Why this score" view and work-style labels, kept out of the JSX so node:test can check them.
 */

/** The three rules of every match score, as the backend names them. */
export const RULE_LABELS = { SKILLS: 'Skills', TITLE: 'Job title', PLACE: 'Place' };

/** What a posting says about how the work is done: [badge kind, short label]. NOT_STATED shows no badge. */
export const WORK_STYLE = {
  AI_CODING: ['warn', 'AI-assisted coding'],
  STRATEGIC: ['good', 'Strategic, cross-functional'],
  MIXED: ['accent', 'AI coding + strategy'],
};

export function workStyleBadge(workStyle) {
  return workStyle ? WORK_STYLE[workStyle.lean] || null : null;
}

/** The phrases behind a work-style label, for its tooltip: `Posting says: "copilot", "stakeholders"`. */
export function workStyleEvidence(workStyle) {
  const phrases = [...(workStyle?.aiCoding || []), ...(workStyle?.strategic || [])];
  return phrases.length ? `Posting says: ${phrases.map(p => `“${p}”`).join(', ')}` : '';
}

/** Score parts in a fixed order, each with its label and share of the maximum (0-100). */
export function scoreParts(parts = []) {
  const order = Object.keys(RULE_LABELS);
  return [...parts]
    .sort((a, b) => order.indexOf(a.rule) - order.indexOf(b.rule))
    .map(part => ({ ...part, label: RULE_LABELS[part.rule] || part.rule, share: part.max ? Math.round(100 * part.points / part.max) : 0 }));
}

/** The label on AI text: who wrote it, so it is never mistaken for Harbor's rules. */
export function aiLabel(ai) {
  if (!ai?.used) return '';
  return `AI · ${ai.sharesWith || 'AI provider'}${ai.model ? ` ${ai.model}` : ''} · may be wrong`;
}

/** The explanation's address for a job, with the career move and whether AI is asked. */
export function explanationPath(jobId, { pivot, ai } = {}) {
  const params = new URLSearchParams();
  if (pivot && pivot !== 'ANY') params.set('pivot', pivot);
  if (ai) params.set('ai', 'true');
  const query = params.toString();
  return `/jobs/${encodeURIComponent(jobId)}/explanation${query ? `?${query}` : ''}`;
}

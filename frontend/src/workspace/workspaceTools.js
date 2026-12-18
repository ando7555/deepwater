// Rules for the AI workspace screen, kept out of the JSX so node:test can check them.

/** Board columns, in the order work flows. Rejected tasks are kept out of the board. */
export const COLUMNS = [
  { status: 'PROPOSED', label: 'Proposed', hint: 'Waiting for your approval' },
  { status: 'APPROVED', label: 'Approved', hint: 'Ready to hand to Claude Code' },
  { status: 'SPEC', also: ['SPEC_REVIEW'], label: 'Spec', hint: 'Autopilot writes and grills the spec; you approve it' },
  { status: 'IN_PROGRESS', label: 'In progress', hint: 'An agent is working on it' },
  { status: 'IN_REVIEW', label: 'In review', hint: 'Check the evidence, then accept or send back' },
  { status: 'DONE', label: 'Done', hint: 'Accepted by you' },
];

export const PRODUCTS = [
  { id: 'ASK_DEEPWATER', label: 'Ask Deepwater' },
  { id: 'ECHO', label: 'Echo' },
  { id: 'AMBER', label: 'Amber' },
  { id: 'HARBOR', label: 'Harbor' },
  { id: 'AI_FASHION', label: 'AI Fashion' },
  { id: 'PLATFORM', label: 'Platform' },
];

export const MCP_URL = 'https://backend-production-c912.up.railway.app/mcp';

export function productLabel(id) {
  return PRODUCTS.find(product => product.id === id)?.label ?? id;
}

/** Tasks grouped by column; anything not on the board (rejected) is counted separately. */
export function groupByColumn(tasks) {
  const groups = Object.fromEntries(COLUMNS.map(column => [column.status, []]));
  let rejected = 0;
  for (const task of tasks || []) {
    const column = COLUMNS.find(c => c.status === task.status || c.also?.includes(task.status));
    if (column) groups[column.status].push(task);
    else rejected += 1;
  }
  return { groups, rejected };
}

/** The moves the owner can make on a task, by status. Agents never get approve, reject or accept. */
export function ownerActions(task, autopilotOn = false) {
  switch (task?.status) {
    case 'PROPOSED': return ['approve', 'reject', 'edit'];
    case 'APPROVED': return ['handoff', 'start', 'edit', ...(autopilotOn && !task.issueNumber ? ['autopilot'] : [])];
    case 'SPEC_REVIEW': return ['approveSpec', 'redoSpec'];
    case 'IN_PROGRESS': return ['handoff', 'evidence'];
    case 'IN_REVIEW': return ['accept', 'sendBack'];
    default: return [];
  }
}

/** "agent:ml-engineer" -> "ML engineer agent"; "owner" -> "You". */
export function actorLabel(actor, roles = []) {
  if (!actor || actor === 'owner') return 'You';
  if (actor === 'github') return 'Autopilot';
  const id = actor.replace(/^agent:/, '');
  const role = roles.find(r => r.id === id);
  return `${role ? role.name : id} agent`;
}

/** Problems that stop a new task from being sent, in the same words the server uses. */
export function taskProblems(form) {
  const problems = [];
  if (!form.title?.trim()) problems.push('Give the task a title.');
  if (form.title && form.title.trim().length > 120) problems.push('Keep the title under 120 characters.');
  if (!form.roleId) problems.push('Pick the role that should do it.');
  if (!form.objective?.trim()) problems.push('Say what the task should achieve.');
  if (criteriaList(form.criteria).length === 0) problems.push('Add at least one acceptance criterion.');
  return problems;
}

/** One criterion per line; blank lines and leading "- " are dropped. */
export function criteriaList(text) {
  return (text || '').split('\n').map(line => line.replace(/^\s*[-*]\s*/, '').trim()).filter(Boolean);
}

/** The one command that connects Claude Code to this workspace (the token is the person's own session token). */
export function mcpCommand(url = MCP_URL) {
  return `claude mcp add --transport http deepwater ${url} --header "Authorization: Bearer $DEEPWATER_TOKEN"`;
}

/** Languages for the voice room: what the browser listens for and the voice it answers in. */
export const VOICE_LANGUAGES = [
  { id: 'en-US', label: 'English' },
  { id: 'pl-PL', label: 'Polski' },
  { id: 'hy-AM', label: 'Հայերեն' },
  { id: 'da-DK', label: 'Dansk' },
];

/** The browser's speech recogniser, or null (Firefox has none: the room then works by typing). */
export function speechRecognizer(win = globalThis.window) {
  return win?.SpeechRecognition || win?.webkitSpeechRecognition || null;
}

/** The conversation as the server wants it: the last turns, user/assistant only, each within the size limit. */
export function talkHistory(turns, { maxTurns = 12, maxChars = 2000 } = {}) {
  return turns.filter(t => (t.role === 'user' || t.role === 'assistant') && t.text?.trim())
    .slice(-maxTurns).map(t => ({ role: t.role, content: t.text.trim().slice(0, maxChars) }));
}

/** Turns saved on the server (oldest first) as voice-room turns; the agent's turns are labelled with the role's name. */
export function savedTurns(turns, roleName) {
  return (turns || []).filter(t => (t.role === 'user' || t.role === 'assistant') && t.text)
    .map(t => ({ role: t.role, text: t.text, who: t.role === 'assistant' ? roleName : undefined, tools: t.tools || [], at: t.at, saved: true }));
}

/** Roles that may turn news into proposals (their contract lists workspace_propose_task). */
export function proposingRoles(roles) {
  return (roles || []).filter(role => role.tools?.includes('workspace_propose_task'));
}

/** Items picked for recombining, at most eight, in the order they were picked. */
export function togglePick(picked, id, max = 8) {
  if (picked.includes(id)) return picked.filter(x => x !== id);
  return picked.length >= max ? picked : [...picked, id];
}

/** One line on the feeds: "5 of 6 feeds answered" with the names of the ones that did not. */
export function sourcesLine(sources) {
  const list = sources || [];
  if (list.length === 0) return 'No news feeds are set on this server.';
  const checked = list.filter(s => s.checkedAt);
  if (checked.length === 0) return `${list.length} feeds, not read yet.`;
  const failed = checked.filter(s => s.error).map(s => s.name);
  const ok = checked.length - failed.length;
  return `${ok} of ${list.length} feeds answered` + (failed.length ? `; not answering: ${failed.join(', ')}.` : '.');
}

/** Server paths for the owner's moves whose names differ from the action. */
export function movePath(action) {
  return { sendBack: 'send-back', approveSpec: 'approve-spec', redoSpec: 'redo-spec' }[action] || action;
}

/** "SPEC_REVIEW" -> "spec review". */
export function statusLabel(status) {
  return (status || '').replaceAll('_', ' ').toLowerCase();
}

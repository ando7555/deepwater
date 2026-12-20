import React, { useCallback, useEffect, useState } from 'react';
import { restClient } from '../app/http.js';
import { Button, EmptyState, ErrorState, Field, FormGrid, Loading, Notice, Panel, Pill, ProblemList, SectionHeading, Tabs, useForm } from '../ui/index.jsx';
import VoiceRoom from './VoiceRoom.jsx';
import StoryPulse from '../story/StoryPulse.jsx';
import NewsRoom from './NewsRoom.jsx';
import { COLUMNS, PRODUCTS, actorLabel, criteriaList, groupByColumn, mcpCommand, movePath, ownerActions, productLabel, statusLabel, taskProblems } from './workspaceTools.js';
import { tabsWith } from '../app/content.js';

// The owner's AI workspace: one board for the tasks the AI roles propose and work on, the roles themselves, and
// how Claude Code (with the deepwater-developer plugin) connects to it. Only the owner sees this screen.

const api = restClient('/api/v1/workspace');

export default function Workspace({ onClose }) {
  const [view, setView] = useState('board');
  const [tasks, setTasks] = useState(null);
  const [roles, setRoles] = useState([]);
  const [open, setOpen] = useState(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [autopilot, setAutopilot] = useState(null);

  const load = useCallback(() => {
    setError('');
    Promise.all([api('/tasks'), api('/roles')]).then(([list, roster]) => { setTasks(list); setRoles(roster); })
      .catch(e => setError(e.message));
    api('/autopilot').then(setAutopilot).catch(() => setAutopilot(null));
  }, []);
  useEffect(load, [load]);

  async function checkGitHub() {
    setNotice('');
    try {
      const { moved } = await api('/autopilot/sync', { method: 'POST' });
      setNotice(moved ? `${moved} ${moved === 1 ? 'task' : 'tasks'} moved.` : 'Nothing new on GitHub yet.');
      load();
    } catch (e) { setNotice(e.message); }
  }

  /** Every move returns the task as it is now; the board reloads so other cards stay true too. */
  async function move(task, action, body = {}) {
    setNotice('');
    try {
      const path = movePath(action);
      const next = await api(`/tasks/${task.id}/${path}`, { method: 'POST', body: { version: task.version, ...body } });
      setOpen(current => current && current.id === next.id ? next : current);
      load();
      return next;
    } catch (e) {
      setNotice(e.message);
      if (e.status === 409) load();
      return null;
    }
  }

  async function openTask(task) {
    try { setOpen(await api(`/tasks/${task.id}`)); } catch (e) { setNotice(e.message); }
  }

  if (!tasks) return error ? <ErrorState title="The workspace didn’t load" error={error} onRetry={load} /> : <Loading label="Loading your AI workspace…" />;
  const waiting = tasks.filter(t => ['PROPOSED', 'SPEC_REVIEW', 'IN_REVIEW'].includes(t.status)).length;
  const autopilotOn = !!autopilot?.enabled;

  return <div className="workspace-app">
    <Tabs label="Workspace sections" value={view} onChange={setView} items={tabsWith('workspace', { board: waiting })} />
    {notice && <Notice tone="error" onDismiss={() => setNotice('')}>{notice}</Notice>}
    {view === 'board' && <AutopilotBar autopilot={autopilot} onCheck={checkGitHub} />}
    {view === 'board' && <Board tasks={tasks} roles={roles} autopilotOn={autopilotOn} onOpen={openTask} onMove={move} />}
    {view === 'news' && <NewsRoom roles={roles} onTasksChanged={load} onOpenBoard={() => setView('board')} />}
    {view === 'pulse' && <StoryPulse onTasksChanged={load} onOpenBoard={() => setView('board')} />}
    {view === 'voice' && <VoiceRoom roles={roles} onTasksChanged={load} />}
    {view === 'new' && <NewTask roles={roles} onCreated={task => { load(); setView('board'); setOpen(task); }} />}
    {view === 'team' && <Team roles={roles} />}
    {view === 'connect' && <Connect />}
    {open && <TaskDetail task={open} roles={roles} autopilotOn={autopilotOn} onMove={move} onClose={() => setOpen(null)} />}
  </div>;
}

/** One line on the story autopilot: on (approved tasks go to GitHub) or off, with a button to read GitHub now. */
function AutopilotBar({ autopilot, onCheck }) {
  if (!autopilot) return null;
  return <div className="workspace-autopilot">
    <Pill tone={autopilot.enabled ? 'soft' : 'muted'}>Autopilot {autopilot.enabled ? 'on' : 'off'}</Pill>
    <small>{autopilot.message}</small>
    {autopilot.enabled && <Button variant="quiet" onClick={onCheck}>Check GitHub</Button>}
  </div>;
}

function GitHubLinks({ task }) {
  if (!task.issueUrl && !task.pullRequestUrl) return null;
  return <div className="workspace-card-tags">
    {task.issueUrl && <a href={task.issueUrl} target="_blank" rel="noreferrer">Issue #{task.issueNumber}</a>}
    {task.pullRequestUrl && <a href={task.pullRequestUrl} target="_blank" rel="noreferrer">Pull request</a>}
  </div>;
}

function Board({ tasks, roles, autopilotOn, onOpen, onMove }) {
  const { groups, rejected } = groupByColumn(tasks);
  if (tasks.length === 0) return <EmptyState title="No tasks yet">Add one under “New task”, or ask a role in Claude Code to propose one with the workspace_propose_task tool.</EmptyState>;
  return <>
    <div className="workspace-board">
      {COLUMNS.map(column => <section key={column.status} className="workspace-column" aria-label={column.label}>
        <header><b>{column.label}</b><span className="count">{groups[column.status].length}</span><small>{column.hint}</small></header>
        {groups[column.status].map(task => <TaskCard key={task.id} task={task} roles={roles} autopilotOn={autopilotOn} onOpen={onOpen} onMove={onMove} />)}
      </section>)}
    </div>
    {rejected > 0 && <p className="muted">{rejected} rejected {rejected === 1 ? 'task is' : 'tasks are'} kept out of the board.</p>}
  </>;
}

function TaskCard({ task, roles, autopilotOn, onOpen, onMove }) {
  const actions = ownerActions(task, autopilotOn);
  return <article className="workspace-card">
    <button type="button" className="workspace-card-title" onClick={() => onOpen(task)}>{task.title}</button>
    <div className="workspace-card-tags"><Pill tone="soft">{productLabel(task.product)}</Pill><Pill tone="muted">{task.roleName}</Pill></div>
    <small>Proposed by {actorLabel(task.proposedBy, roles)}</small>
    <GitHubLinks task={task} />
    {task.status === 'SPEC' && <small className="muted">Autopilot is writing the spec…</small>}
    {actions.includes('approveSpec') && <div className="workspace-card-actions">
      <Button variant="quiet" onClick={() => onOpen(task)}>Read the spec</Button>
    </div>}
    {actions.includes('approve') && <div className="workspace-card-actions">
      <Button onClick={() => onMove(task, 'approve')}>Approve</Button>
      <Button variant="quiet" onClick={() => onOpen(task)}>Look first</Button>
    </div>}
    {actions.includes('accept') && <div className="workspace-card-actions">
      <Button variant="quiet" onClick={() => onOpen(task)}>Check evidence</Button>
    </div>}
    {actions.includes('handoff') && task.handoff && <div className="workspace-card-actions"><CopyButton text={task.handoff} label="Copy for Claude Code" /></div>}
  </article>;
}

function TaskDetail({ task, roles, autopilotOn, onMove, onClose }) {
  const actions = ownerActions(task, autopilotOn);
  const [note, setNote] = useState('');
  return <Panel className="workspace-detail" aria-label="Task detail">
    <SectionHeading eyebrow={`${productLabel(task.product)} · ${task.roleName} · ${statusLabel(task.status)}`} title={task.title}
      action={<Button variant="quiet" onClick={onClose}>Close</Button>} />
    <p>{task.objective}</p>
    <b>Acceptance criteria</b>
    <ul>{task.acceptanceCriteria.map(c => <li key={c}>{c}</li>)}</ul>
    <GitHubLinks task={task} />
    {actions.includes('approveSpec') && <p className="muted">The spec and its grill record are on the GitHub issue. Answer any open decision there, then approve the spec to let the autopilot write the code, or ask for a redo.</p>}
    {task.evidence && <><b>Evidence</b><pre className="workspace-evidence">{task.evidence}</pre></>}
    {task.handoff && <><b>Hand-off for Claude Code</b>
      <p className="muted">Paste this into Claude Code with the deepwater-developer plugin. It starts the spec-driven flow for this task and tells the agent how to report back.</p>
      <pre className="workspace-handoff">{task.handoff}</pre><CopyButton text={task.handoff} label="Copy" /></>}
    {(actions.includes('reject') || actions.includes('sendBack') || actions.includes('evidence') || actions.includes('redoSpec')) &&
      <Field label={actions.includes('evidence') ? 'Evidence (pull request link and test result lines)' : 'Note for the agent'} optional={!actions.includes('evidence')}
        as="textarea" rows={3} value={note} onChange={e => setNote(e.target.value)} />}
    <div className="workspace-card-actions">
      {actions.includes('approve') && <Button onClick={() => onMove(task, 'approve')}>Approve</Button>}
      {actions.includes('reject') && <Button variant="danger" onClick={() => onMove(task, 'reject', { note })}>Reject</Button>}
      {actions.includes('autopilot') && <Button onClick={() => onMove(task, 'autopilot')}>Send to autopilot</Button>}
      {actions.includes('start') && <Button variant="quiet" onClick={() => onMove(task, 'start')}>Mark as started</Button>}
      {actions.includes('approveSpec') && <Button onClick={() => onMove(task, 'approveSpec')}>Approve spec</Button>}
      {actions.includes('redoSpec') && <Button variant="quiet" onClick={() => onMove(task, 'redoSpec', { note })}>Redo spec</Button>}
      {actions.includes('evidence') && <Button onClick={() => onMove(task, 'evidence', { note })}>Send for review</Button>}
      {actions.includes('accept') && <Button onClick={() => onMove(task, 'accept')}>Accept as done</Button>}
      {actions.includes('sendBack') && <Button variant="quiet" onClick={() => onMove(task, 'sendBack', { note })}>Send back</Button>}
    </div>
    {task.events?.length > 0 && <><b>Activity</b>
      <ol className="workspace-activity">{task.events.map((event, i) => <li key={i}>
        <span>{actorLabel(event.actor, roles)}</span> {statusLabel(event.action)}
        <time dateTime={event.at}> · {new Date(event.at).toLocaleString()}</time>{event.detail && <p>{event.detail}</p>}</li>)}</ol></>}
  </Panel>;
}

function NewTask({ roles, onCreated }) {
  const [form, set] = useForm({ title: '', product: 'ASK_DEEPWATER', roleId: roles[0]?.id || '', objective: '', criteria: '' });
  const [problems, setProblems] = useState([]);
  const [saving, setSaving] = useState(false);
  async function submit(event) {
    event.preventDefault();
    const found = taskProblems(form);
    setProblems(found);
    if (found.length) return;
    setSaving(true);
    try {
      onCreated(await api('/tasks', { method: 'POST', body: { title: form.title, product: form.product, roleId: form.roleId,
        objective: form.objective, acceptanceCriteria: criteriaList(form.criteria) } }));
    } catch (e) { setProblems([e.message]); } finally { setSaving(false); }
  }
  return <Panel as="form" onSubmit={submit}>
    <SectionHeading eyebrow="NEW TASK" title="What should the team do?" lead="Tasks you add start as proposed, like the ones the agents suggest. Approve it on the board when it reads right." />
    <FormGrid>
      <Field label="Title" wide value={form.title} onChange={set('title')} placeholder="Stream Ask Deepwater replies token by token" maxLength={120} />
      <Field label="Product" as="select" value={form.product} onChange={set('product')}>{PRODUCTS.map(p => <option key={p.id} value={p.id}>{p.label}</option>)}</Field>
      <Field label="Role" as="select" value={form.roleId} onChange={set('roleId')}>{roles.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}</Field>
      <Field label="Objective" wide as="textarea" rows={3} value={form.objective} onChange={set('objective')} placeholder="What should be true afterwards, and why it matters." />
      <Field label="Acceptance criteria" hint="One per line. Given / When / Then works well." wide as="textarea" rows={4} value={form.criteria} onChange={set('criteria')} />
    </FormGrid>
    <ProblemList problems={problems} />
    <Button type="submit" disabled={saving}>{saving ? 'Saving…' : 'Propose task'}</Button>
  </Panel>;
}

function Team({ roles }) {
  return <div className="workspace-team">
    {roles.map(role => <Panel key={role.id} className="workspace-role">
      <SectionHeading eyebrow={role.id} title={role.name} lead={role.purpose} level={3} />
      <div className="workspace-role-lists">
        <div><b>Does</b><ul>{role.does.map(x => <li key={x}>{x}</li>)}</ul></div>
        <div><b>Never</b><ul>{role.doesNot.map(x => <li key={x}>{x}</li>)}</ul></div>
        <div><b>Hands back</b><ul>{role.handsBack.map(x => <li key={x}>{x}</li>)}</ul></div>
      </div>
      <small>Workspace tools: {role.tools.join(', ')}. In Claude Code: “use the {role.id} agent”.</small>
    </Panel>)}
  </div>;
}

function Connect() {
  return <Panel className="workspace-connect">
    <SectionHeading eyebrow="CONNECT CLAUDE CODE" title="Three steps, once per computer" lead="Claude Code is the IDE. The deepwater-developer plugin gives it the five roles and the spec-driven flow; the Deepwater MCP server lets those roles read and update this board." />
    <ol className="workspace-steps">
      <li><b>Install the plugin</b> from your clone of the repository (inside Claude Code):
        <pre>{'/plugin marketplace add <path-to>/deepwater/ai-workspace/deepwater-developer\n/plugin install deepwater-developer@deepwater'}</pre></li>
      <li><b>Put your session token in an environment variable.</b> In this browser, open the developer console and run <code>sessionStorage.getItem('deepwater-token')</code>. Set it as <code>DEEPWATER_TOKEN</code> in your terminal. Never paste it into a chat or a file in the repository. It lasts 7 days.</li>
      <li><b>Connect the MCP server.</b> Opening Claude Code in the deepwater folder is enough: its <code>.mcp.json</code> names the server and reads <code>DEEPWATER_TOKEN</code>; approve “deepwater” when asked. Anywhere else, run:<pre>{mcpCommand()}</pre><CopyButton text={mcpCommand()} label="Copy command" /></li>
    </ol>
    <p>Then, in Claude Code: <em>“use the product-manager agent to read the workspace board”</em>, or copy a task’s hand-off from the board.</p>
  </Panel>;
}

function CopyButton({ text, label }) {
  const [done, setDone] = useState(false);
  return <Button variant="quiet" onClick={() => navigator.clipboard?.writeText(text).then(() => { setDone(true); setTimeout(() => setDone(false), 1500); })}>
    {done ? 'Copied' : label}</Button>;
}

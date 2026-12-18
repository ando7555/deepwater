import React, { useEffect, useState } from 'react';
import { restClient } from './app/http.js';
import { ErrorState, Loading, Notice, Segmented } from './ui/index.jsx';
import { countdownText, groupByPhase, percentDone, stateLabel, waitingText } from './harborMove.js';
import { LIMITS } from './app/content.js';

// Harbor's move planner: a step-by-step checklist for moving to Denmark, built from the official Danish sites.

const move = restClient('/api/v1/harbor/move');

const TRACKS = [{ id: 'EU', label: 'EU/EEA or Swiss citizen' }, { id: 'NON_EU', label: 'I need a work permit' }];

export default function HarborMove({ onOpenJobs, onOpenEcho }) {
  const [plan, setPlan] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [error, setError] = useState('');
  const [open, setOpen] = useState(null);

  const load = () => { setLoadError(null); move('').then(setPlan).catch(setLoadError); };
  useEffect(load, []);

  async function save(path, body) {
    try { setPlan(await move(path, { method: 'PUT', body })); setError(''); } catch (e) { setError(e.message); }
  }

  if (!plan) return loadError ? <ErrorState title="Your move plan didn’t load" error={loadError} onRetry={load} /> : <Loading label="Loading your move plan…" />;

  const next = plan.steps.find(step => step.id === plan.nextStepId);
  const countdown = countdownText(plan);
  const percent = percentDone(plan);
  const actions = { jobs: onOpenJobs, echo: onOpenEcho };

  return <section className="harbor-move">
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    <div className="panel harbor-card move-head">
      <p className="eyebrow">YOUR MOVE TO {plan.countryName.toUpperCase()}</p>
      <h2>{plan.track ? `${plan.done} of ${plan.total} steps done` : 'Which route applies to you?'}</h2>
      {plan.track && <div className="move-bar" role="progressbar" aria-valuemin="0" aria-valuemax="100" aria-valuenow={percent} aria-label="Steps done">
        <span style={{ width: `${percent}%` }} /></div>}
      <div className="move-settings">
        <div className="move-setting"><span className="harbor-label">Your route</span>
          <Segmented label="Your route" options={TRACKS} value={plan.track} onChange={track => save('', { track, moveDate: plan.moveDate })} />
          {!plan.trackChosen && plan.track && <small>From the citizenship on your talent profile.</small>}
        </div>
        <label className="move-setting"><span className="harbor-label">Target move date</span>
          <input type="date" value={plan.moveDate || ''} onChange={e => save('', { track: plan.trackChosen ? plan.track : null, moveDate: e.target.value })} />
        </label>
      </div>
      {countdown && <p className="move-countdown">{countdown}</p>}
    </div>

    {!plan.track && <p className="harbor-hint">Pick your route above, or set your citizenship group on the talent profile. EU/EEA and Swiss citizens can work in Denmark without a work permit; everyone else needs one first.</p>}

    {next && <article className="panel move-next">
      <p className="eyebrow">DO THIS NEXT</p>
      <h3>{next.title}</h3>
      <p>{next.why}</p>
      <div className="harbor-actions">
        <button type="button" onClick={() => setOpen(next.id)}>Show how</button>
        <button type="button" className="secondary" onClick={() => save(`/steps/${next.id}`, { status: 'DONE' })}>Mark as done</button>
      </div>
    </article>}
    {plan.track && !next && plan.done < plan.total && <p className="harbor-hint">Every open step is waiting on another one. Tick the steps you have finished to unlock the rest.</p>}
    {plan.track && plan.done === plan.total && plan.total > 0 && <Notice tone="good">Every step is done. Velkommen til Danmark!</Notice>}

    {groupByPhase(plan).map(phase => <section key={phase.id} className="move-phase" aria-label={phase.title}>
      <h3 className="move-phase-title">{phase.title}<small>{phase.steps.filter(s => s.state === 'DONE' || s.state === 'SKIPPED').length}/{phase.steps.length}</small></h3>
      <ol className="move-steps">
        {phase.steps.map(step => <MoveStep key={step.id} step={step} open={open === step.id} next={step.id === plan.nextStepId}
          onToggle={() => setOpen(open === step.id ? null : step.id)} onSave={body => save(`/steps/${step.id}`, body)} action={actions[step.app]} />)}
      </ol>
    </section>)}

    <small className="move-disclaimer">{plan.disclaimer}</small>
  </section>;
}

function MoveStep({ step, open, next, onToggle, onSave, action }) {
  const [note, setNote] = useState(step.note ?? '');
  useEffect(() => setNote(step.note ?? ''), [step.note]);
  const closed = step.state === 'DONE' || step.state === 'SKIPPED';
  const waiting = waitingText(step);
  return <li className={`panel move-step ${step.state.toLowerCase()}${next ? ' is-next' : ''}`}>
    <div className="move-step-head">
      <button type="button" className="move-check" aria-pressed={step.state === 'DONE'} aria-label={step.state === 'DONE' ? `Mark “${step.title}” as not done` : `Mark “${step.title}” as done`}
        onClick={() => onSave({ status: step.state === 'DONE' ? 'TODO' : 'DONE' })}>{step.state === 'DONE' ? '✓' : ''}</button>
      <button type="button" className="move-step-title" aria-expanded={open} onClick={onToggle}>
        <b>{step.title}</b>
        <small>{stateLabel(step)}{waiting ? ` · ${waiting}` : ''}{step.note && !open ? ` · ${step.note}` : ''}</small>
      </button>
    </div>
    {step.hint && <p className="move-hint">{step.hint}</p>}
    {open && <div className="move-step-body">
      <p>{step.why}</p>
      {step.how.length > 0 && <ul>{step.how.map(line => <li key={line}>{line}</li>)}</ul>}
      <div className="harbor-actions">
        {step.source && <a href={step.source.url} target="_blank" rel="noreferrer">{step.source.name} ↗</a>}
        {action && <button type="button" className="secondary" onClick={action}>{step.app === 'jobs' ? 'Open matched jobs' : 'Practise Danish in Echo'}</button>}
      </div>
      <label className="harbor-note">Your note<input maxLength={LIMITS.longText} value={note} placeholder="Appointment date, case number, contact…"
        onChange={e => setNote(e.target.value)} onBlur={() => { if (note !== (step.note ?? '')) onSave({ status: step.status, note }); }} /></label>
      <div className="harbor-actions">
        {!closed && step.status !== 'DOING' && <button type="button" className="secondary" onClick={() => onSave({ status: 'DOING' })}>I’m working on it</button>}
        {!closed && <button type="button" className="link" onClick={() => onSave({ status: 'SKIPPED' })}>Not needed for me</button>}
        {closed && <button type="button" className="link" onClick={() => onSave({ status: 'TODO' })}>Reopen</button>}
      </div>
    </div>}
  </li>;
}

import React, { useEffect, useState } from 'react';
import { restClient } from '../app/http.js';
import { Button, EmptyState, ErrorState, Loading, Notice, Panel } from '../ui/index.jsx';
import { signalLabel } from './storyTools.js';

const pulse = restClient('/api/v1/workspace/story-pulse');

function Counts({ title, rows, label = value => value }) {
  return <Panel className="story-pulse-group">
    <h3>{title}</h3>
    {rows.length === 0 ? <p className="muted">No group is big enough yet.</p>
      : <ul>{rows.map(row => <li key={row.value}><span>{label(row.value)}</span><b>{row.people}</b></li>)}</ul>}
  </Panel>;
}

/**
 * The owner's Story pulse: how many people told stories about each life event and profession. Anonymous: no text,
 * no names, and no group under five people. One button lets the product manager role turn the top themes into
 * proposals on the board; nothing starts until the owner approves.
 */
export default function StoryPulse({ onTasksChanged, onOpenBoard }) {
  const [data, setData] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const load = () => { setLoadError(null); pulse('').then(setData).catch(setLoadError); };
  useEffect(load, []);
  if (!data) return loadError ? <ErrorState title="Story pulse didn’t load" error={loadError} onRetry={load} /> : <Loading label="Counting stories…" />;

  async function propose() {
    setBusy(true); setError(''); setMessage('');
    try { const result = await pulse('/proposals', { method: 'POST' }); setMessage(result.message); if (result.tasks.length) onTasksChanged?.(); }
    catch (e) { setError(e.message); } finally { setBusy(false); }
  }

  const empty = data.lifeEvents.length === 0 && data.professions.length === 0;
  return <div className="story-pulse">
    <p className="muted">People per theme. Anonymous: no text, no names, groups of {data.minGroup}+ only.</p>
    {empty ? <EmptyState title="Not enough stories yet">A theme shows once {data.minGroup} people share it.</EmptyState>
      : <div className="story-pulse-grid">
        <Counts title="Life events" rows={data.lifeEvents} label={signalLabel} />
        <Counts title="Professions" rows={data.professions} />
      </div>}
    <div className="story-pulse-actions">
      <Button onClick={propose} disabled={busy || empty}>{busy ? 'Proposing…' : 'Product manager: propose'}</Button>
      {message && <Button variant="quiet" onClick={onOpenBoard}>Open board</Button>}
    </div>
    {message && <Notice tone="good">{message}</Notice>}
    {error && <Notice tone="error">{error}</Notice>}
  </div>;
}

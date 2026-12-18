import React, { useCallback, useEffect, useState } from 'react';
import { restClient } from '../app/http.js';
import { Button, EmptyState, ErrorState, Field, Loading, Notice, Panel, SectionHeading, Segmented } from '../ui/index.jsx';
import { NewsCard } from '../news/AiNewsFeed.jsx';
import { TOPICS, newsQuery } from '../news/newsTools.js';
import { proposingRoles, sourcesLine, togglePick } from './workspaceTools.js';

// The workspace's news room: the AI news knowledge base as the owner sees it. Pick items (or let the role pick the
// freshest), and one AI role recombines them into task proposals that wait on the board. The answer can be heard aloud.

const api = restClient('/api/v1/workspace');

export default function NewsRoom({ roles, onTasksChanged, onOpenBoard }) {
  const [topic, setTopic] = useState('');
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [picked, setPicked] = useState([]);
  const [roleId, setRoleId] = useState('product-manager');
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState(null);
  const [result, setResult] = useState(null);
  const proposers = proposingRoles(roles);

  const load = useCallback(() => {
    setError('');
    api(`/news${newsQuery({ topic })}`).then(setData).catch(e => setError(e.message));
  }, [topic]);
  useEffect(load, [load]);

  async function refresh() {
    try {
      const answer = await api('/news/refresh', { method: 'POST' });
      setNotice({ tone: 'info', text: answer.message });
      setTimeout(load, 15000);
    } catch (e) { setNotice({ tone: 'error', text: e.message }); }
  }

  async function recombine() {
    setBusy(true); setNotice(null); setResult(null);
    try {
      const answer = await api('/news/recombine', { method: 'POST', body: { roleId, newsIds: picked } });
      setResult(answer);
      setPicked([]);
      load();
      if (answer.toolsUsed?.includes('workspace_propose_task')) onTasksChanged?.();
    } catch (e) { setNotice({ tone: 'error', text: e.message }); } finally { setBusy(false); }
  }

  function listen(text) {
    if (typeof window === 'undefined' || !window.speechSynthesis || !text) return;
    window.speechSynthesis.cancel();
    window.speechSynthesis.speak(new SpeechSynthesisUtterance(text));
  }

  if (!data) return error ? <ErrorState title="The news didn’t load" error={error} onRetry={load} /> : <Loading label="Loading the news…" />;
  const proposed = result?.toolsUsed?.filter(t => t === 'workspace_propose_task').length || 0;

  return <div className="workspace-news">
    <Panel className="workspace-news-recombine">
      <SectionHeading eyebrow="KNOWLEDGE BASE · AI NEWS FOR SOFTWARE ENGINEERING" title="Turn the news into direction"
        lead={`Pick up to eight items, or none to let the role take the freshest unused ones. The role proposes one to three tasks; they wait on the board for your approval.${data.dailyIdeas ? ' The product manager also does this once a day by itself.' : ''}`} />
      {!data.modelOn && <Notice tone="info">No AI model is configured on the server, so the roles cannot recombine yet. The news itself still updates.</Notice>}
      <div className="workspace-news-controls">
        <Field label="Role" as="select" value={roleId} onChange={e => setRoleId(e.target.value)}>
          {proposers.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}</Field>
        <Button onClick={recombine} disabled={busy || !data.modelOn}>
          {busy ? 'Recombining…' : picked.length ? `Recombine ${picked.length} picked` : 'Recombine the freshest'}</Button>
        <Button variant="quiet" onClick={refresh} disabled={data.refreshing}>{data.refreshing ? 'Reading feeds…' : 'Refresh news'}</Button>
      </div>
      <small className="muted">{sourcesLine(data.sources)}</small>
      {notice && <Notice tone={notice.tone} onDismiss={() => setNotice(null)}>{notice.text}</Notice>}
      {result && <div className="workspace-news-result" aria-live="polite">
        <b>{result.roleName}</b>
        <p>{result.text}</p>
        <div className="workspace-card-actions">
          <Button variant="quiet" onClick={() => listen(result.text)}>Hear it</Button>
          {proposed > 0 && <Button onClick={onOpenBoard}>See {proposed === 1 ? 'the proposal' : `${proposed} proposals`} on the board</Button>}
        </div>
        <small className="muted">Continue the conversation by voice under “Talk” with the {result.roleName.toLowerCase()}.</small>
      </div>}
    </Panel>
    <Segmented label="News topic" options={TOPICS} value={topic} onChange={setTopic} />
    {data.items.length === 0 ? <EmptyState title="No news yet">Press “Refresh news”, or wait for the next read (every three hours).</EmptyState>
      : <ol className="ai-news-list">{data.items.map(item => <NewsCard key={item.id} item={item}>
        <label className="workspace-news-pick">
          <input type="checkbox" checked={picked.includes(item.id)} onChange={() => setPicked(current => togglePick(current, item.id))} />
          {item.usedAt ? 'Already recombined · pick again' : 'Pick for recombining'}
        </label>
      </NewsCard>)}</ol>}
  </div>;
}

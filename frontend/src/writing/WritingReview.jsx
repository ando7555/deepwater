import React, { useEffect, useState } from 'react';
import { request } from '../app/http.js';
import { usePhoto } from '../app/photos.js';
import { Button, ErrorState, Loading, Notice, Pill } from '../ui/index.jsx';
import CheckView from './CheckView.jsx';
import { MARK_TYPES, draftFrom, draftScore } from './writingTools.js';

/** The teacher's queue: each handwritten text with the AI's first check, which the teacher corrects and confirms. */
export default function WritingReview() {
  const [items, setItems] = useState(null);
  const [error, setError] = useState(null);
  const [open, setOpen] = useState('');

  async function load() {
    setError(null);
    try { setItems(await request('/api/v1/writing/review')); } catch (failure) { setError(failure); }
  }
  useEffect(() => { load(); }, []);

  if (!items) return error ? <ErrorState title="The writing queue didn’t load" error={error} onRetry={load} /> : <Loading label="Loading handwritten texts…" />;
  const waiting = items.filter(item => item.status !== 'VERIFIED');
  return <section className="writing-review panel" aria-labelledby="writing-review-title">
    <p className="eyebrow">HANDWRITTEN TEXTS</p>
    <h3 id="writing-review-title">{waiting.length ? `${waiting.length} waiting for your check` : 'Nothing waiting for your check'}</h3>
    <p>The AI has read and marked each text. Compare it with the photo, fix what it got wrong, then confirm. The learner sees the marks only after you confirm.</p>
    <ul className="writing-review-list">
      {items.map(item => <li key={item.id}>
        <button type="button" className="writing-submission-head" aria-expanded={open === item.id} onClick={() => setOpen(open === item.id ? '' : item.id)}>
          <b>{item.learner} · {item.task?.title}</b>
          <small>{new Date(item.createdAt).toLocaleString()} · {item.status === 'VERIFIED' ? `Confirmed · ${item.check?.scorePercent}%` : item.aiCheck ? `AI: ${item.aiCheck.scorePercent}%` : 'No AI check'}</small>
        </button>
        {open === item.id && <ReviewItem item={item} onDone={updated => { setItems(items.map(i => i.id === updated.id ? updated : i)); setOpen(''); }} />}
      </li>)}
    </ul>
  </section>;
}

function ReviewItem({ item, onDone }) {
  const [draft, setDraft] = useState(() => draftFrom(item));
  const [override, setOverride] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const pages = Array.from({ length: item.pages }, (_, index) => index);
  const computed = draftScore(draft, item.task);
  const set = (key, value) => setDraft(current => ({ ...current, [key]: value }));
  const setMark = (index, key, value) => set('marks', draft.marks.map((mark, i) => i === index ? { ...mark, [key]: value } : mark));

  async function confirm() {
    setBusy(true); setError('');
    try {
      const body = { ...draft, scorePercent: override === '' ? null : Number(override) };
      onDone(await request(`/api/v1/writing/review/${item.id}`, { method: 'PUT', body }));
    } catch (failure) { setError(failure.message); }
    finally { setBusy(false); }
  }

  return <div className="writing-review-item">
    {item.note && <Notice>{item.note}</Notice>}
    <div className="writing-review-grid">
      <div className="writing-review-pages">{pages.map(page => <PageImage key={page} id={item.id} page={page} />)}</div>
      <div className="writing-review-form">
        <p className="writing-prompt" lang={item.task?.language}><b>Task:</b> {item.task?.prompt} <small>({item.task?.minWords}–{item.task?.maxWords} words)</small></p>
        <label className="ui-field wide"><span className="ui-label">What the learner wrote (keep their mistakes)</span>
          <textarea rows="6" value={draft.transcript} onChange={event => set('transcript', event.target.value)} lang={item.task?.language} /></label>
        <p className="writing-count">{computed.words} words{computed.penalty ? ` · −${computed.penalty}% for length` : ''}</p>
        <fieldset className="writing-marks-edit"><legend>Mistakes</legend>
          {draft.marks.map((mark, index) => <div key={index} className="writing-mark-row">
            <input aria-label="Written" value={mark.original} onChange={event => setMark(index, 'original', event.target.value)} />
            <span aria-hidden="true">→</span>
            <input aria-label="Correct" value={mark.corrected} onChange={event => setMark(index, 'corrected', event.target.value)} />
            <select aria-label="Kind" value={mark.type} onChange={event => setMark(index, 'type', event.target.value)}>
              {MARK_TYPES.map(type => <option key={type.id} value={type.id}>{type.label}</option>)}</select>
            <Button variant="link" onClick={() => set('marks', draft.marks.filter((_, i) => i !== index))}>Remove</Button>
          </div>)}
          <Button variant="quiet" onClick={() => set('marks', [...draft.marks, { original: '', corrected: '', type: 'SPELLING', explanation: '' }])}>Add a mistake</Button>
        </fieldset>
        <fieldset className="writing-points-edit"><legend>Missing from the task</legend>
          {(item.task?.points || []).map(point => <label key={point} className="choice"><input type="checkbox" checked={draft.missingPoints.includes(point)}
            onChange={event => set('missingPoints', event.target.checked ? [...draft.missingPoints, point] : draft.missingPoints.filter(p => p !== point))} /><span>{point}</span></label>)}
        </fieldset>
        <fieldset className="writing-criteria-edit"><legend>Score (0–25 each)</legend>
          {[['task', 'Task'], ['coherence', 'Organisation'], ['vocabulary', 'Vocabulary'], ['grammar', 'Grammar']].map(([key, label]) =>
            <label key={key}>{label}<input type="number" min="0" max="25" value={draft.criteria[key]}
              onChange={event => set('criteria', { ...draft.criteria, [key]: Number(event.target.value) })} /></label>)}
          <label>Final %<input type="number" min="0" max="100" placeholder={String(computed.score)} value={override} onChange={event => setOverride(event.target.value)} /></label>
        </fieldset>
        <label className="ui-field wide"><span className="ui-label">Comment for the learner ({item.task?.language === 'pl' ? 'Polish' : 'Danish'})</span>
          <textarea rows="2" value={draft.comment} onChange={event => set('comment', event.target.value)} lang={item.task?.language} /></label>
        <label className="ui-field wide"><span className="ui-label">Same in English (optional)</span>
          <textarea rows="2" value={draft.commentEnglish} onChange={event => set('commentEnglish', event.target.value)} /></label>
        {error && <Notice tone="error">{error}</Notice>}
        <div className="writing-review-actions">
          <Pill tone="soft">Learner sees {override === '' ? computed.score : override}%</Pill>
          <Button disabled={busy} onClick={confirm}>{busy ? 'Confirming…' : item.status === 'VERIFIED' ? 'Save changes' : 'Confirm and send to the learner'}</Button>
        </div>
      </div>
    </div>
    {item.aiCheck && <details className="writing-ai-original"><summary>The AI’s first check</summary><CheckView check={item.aiCheck} task={item.task} grammar={item.aiGrammar} /></details>}
  </div>;
}

function PageImage({ id, page }) {
  const url = usePhoto(`/api/v1/writing/submissions/${id}/pages/${page}`);
  return url ? <a href={url} target="_blank" rel="noreferrer"><img className="writing-page" src={url} alt={`Handwritten page ${page + 1}`} /></a> : <div className="writing-page loading" />;
}

import React, { useEffect, useState } from 'react';
import { request } from '../app/http.js';
import { prepareUpload, usePhoto } from '../app/photos.js';
import { Button, EmptyState, ErrorState, Loading, Notice, Pill } from '../ui/index.jsx';
import CheckView from './CheckView.jsx';
import { statusLabel } from './writingTools.js';

const MAX_PAGES = 3;

/**
 * Writing by hand, like in the exam: pick a task, write it on paper, take a photo of the page, hand it in.
 * The AI checks it first, the teacher verifies, then the marks appear here.
 */
export default function WritingPractice({ languageCode, languageName }) {
  const [data, setData] = useState(null);
  const [mine, setMine] = useState([]);
  const [loadError, setLoadError] = useState(null);
  const [openTask, setOpenTask] = useState('');

  async function load() {
    setLoadError(null);
    try {
      const [tasks, submissions] = await Promise.all([
        request(`/api/v1/writing/tasks?language=${encodeURIComponent(languageCode)}`),
        request('/api/v1/writing/submissions')]);
      setData(tasks); setMine(submissions);
    } catch (error) { setLoadError(error); }
  }
  useEffect(() => { load(); }, [languageCode]);

  if (!data) return loadError ? <ErrorState title="Writing didn’t load" error={loadError} onRetry={load} /> : <Loading label="Loading writing tasks…" />;
  const ours = mine.filter(item => item.task?.language === languageCode);

  return <section className="writing panel" aria-labelledby="writing-title">
    <p className="eyebrow">WRITING BY HAND · LIKE IN THE EXAM</p>
    <h2 id="writing-title">Write on paper, hand in a photo</h2>
    <p className="writing-lead">Choose a task, write it by hand, then take a photo of the page. {data.aiCheck
      ? 'If you allow it, the AI checks it first (words, mistakes, missing points); your teacher then verifies the check, and you see the marks here.'
      : 'Your teacher checks it and you see the marks here.'}</p>
    {data.tasks.length === 0 && <EmptyState title={`No ${languageName} writing tasks yet.`} />}
    <ol className="writing-tasks">
      {data.tasks.map(task => <li key={task.id} className="writing-task">
        <button type="button" className="writing-task-head" aria-expanded={openTask === task.id} onClick={() => setOpenTask(openTask === task.id ? '' : task.id)}>
          <Pill>{task.level}</Pill><b>{task.title}</b><small>{task.genre} · {task.minWords}–{task.maxWords} words</small>
        </button>
        {openTask === task.id && <TaskHandIn task={task} aiCheck={data.aiCheck} sharesWith={data.aiSharesWith}
          onHandedIn={submission => { setMine(current => [submission, ...current]); setOpenTask(''); }} />}
      </li>)}
    </ol>
    {ours.length > 0 && <div className="writing-mine">
      <h3>Your texts</h3>
      <ul>{ours.map(item => <Submission key={item.id} item={item} />)}</ul>
    </div>}
  </section>;
}

function TaskHandIn({ task, aiCheck, sharesWith, onHandedIn }) {
  const [files, setFiles] = useState([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [aiConsent, setAiConsent] = useState(false);
  const useAi = Boolean(aiCheck && sharesWith && aiConsent);

  function add(list) {
    const chosen = [...files, ...Array.from(list || [])].slice(0, MAX_PAGES);
    setFiles(chosen); setError('');
  }

  async function handIn() {
    setBusy(true); setError('');
    try {
      const form = new FormData();
      if (useAi) form.append('aiConsent', 'true');
      for (const [index, file] of files.entries()) form.append('pages', await prepareUpload(file, 2000), `page-${index + 1}.jpg`);
      onHandedIn(await request(`/api/v1/writing/tasks/${task.id}/submissions`, { method: 'POST', form, timeoutMs: 180000 }));
    } catch (failure) { setError(failure.message || 'The photo could not be handed in.'); }
    finally { setBusy(false); }
  }

  return <div className="writing-hand-in">
    <p className="writing-prompt" lang={task.language}>{task.prompt}</p>
    <p className="writing-prompt-en">{task.promptEnglish}</p>
    <p className="writing-length"><b>{task.minWords}–{task.maxWords} words.</b> Too few or too many words lowers the score.</p>
    <div className="writing-points"><b>Your text must include:</b><ul lang={task.language}>{task.points.map(point => <li key={point}>{point}</li>)}</ul></div>
    <ol className="writing-steps"><li>Write the text by hand on paper. Write clearly, with spaces between words.</li>
      <li>Take a photo of each page (up to {MAX_PAGES}), straight from above, in good light.</li><li>Hand it in.</li></ol>
    <label className="writing-photo">
      <input type="file" accept="image/*" capture="environment" multiple disabled={busy || files.length >= MAX_PAGES}
        onChange={event => { add(event.target.files); event.target.value = ''; }} />
      <span>{files.length ? `Add another page (${files.length}/${MAX_PAGES})` : 'Take or choose a photo of your page'}</span>
    </label>
    {files.length > 0 && <ul className="writing-files">{files.map((file, index) => <li key={index}>Page {index + 1}: {file.name || 'photo'}
      <Button variant="link" onClick={() => setFiles(files.filter((_, i) => i !== index))} disabled={busy}>Remove</Button></li>)}</ul>}
    {aiCheck && sharesWith && <label className="exam-consent">
      <input type="checkbox" checked={aiConsent} disabled={busy} onChange={event => setAiConsent(event.target.checked)} />
      <span>Let {sharesWith}’s AI make the first check. The photos go to {sharesWith}, then to your teacher. Without this tick only your teacher sees them.</span>
    </label>}
    <small className="writing-privacy">Your photos stay private to you and your teacher.</small>
    {error && <Notice tone="error">{error}</Notice>}
    <Button disabled={!files.length || busy} onClick={handIn}>{busy ? (useAi ? 'Handing in and checking… (up to a minute)' : 'Handing in…') : 'Hand in'}</Button>
  </div>;
}

function Submission({ item }) {
  const [open, setOpen] = useState(item.status === 'VERIFIED');
  const photo = usePhoto(open ? `/api/v1/writing/submissions/${item.id}/pages/0` : null);
  return <li className={`writing-submission ${item.status === 'VERIFIED' ? 'done' : 'waiting'}`}>
    <button type="button" className="writing-submission-head" aria-expanded={open} onClick={() => setOpen(!open)}>
      <b>{item.task?.title || 'Writing task'}</b>
      <small>{new Date(item.createdAt).toLocaleDateString()} · {statusLabel(item.status)}{item.check ? ` · ${item.check.scorePercent}%` : ''}</small>
    </button>
    {open && <div className="writing-submission-body">
      {photo && <img className="writing-page" src={photo} alt="Your handwritten page" />}
      {item.check ? <CheckView check={item.check} task={item.task} /> : <p className="check-note">{item.note}</p>}
    </div>}
  </li>;
}

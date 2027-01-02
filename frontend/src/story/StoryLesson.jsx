import React, { useEffect, useState } from 'react';
import { restClient } from '../app/http.js';
import { canSpeak, speak } from '../speech.js';
import { Button, Choice, ErrorState, Field, Icon, Loading, Notice, Panel, Segmented } from '../ui/index.jsx';
import { stories } from './StoryComposer.jsx';
import { RETELL_MODES, missingWords, retellScore } from './storyTools.js';

const lessons = restClient('/api/v1/echo/story-lessons');

/**
 * Echo's story lesson. The same pattern for every language: the story in the language you learn (big) with the
 * original under it (small) and a play button, 3-5 key chunks that become phrase cards, a retell drill and a link
 * to the exam practice for that language. Ready stories work everywhere; your own story needs the AI model.
 */
export default function StoryLesson({ languageCode, onCardsSaved, onExam }) {
  const [catalog, setCatalog] = useState(null);
  const [mine, setMine] = useState([]);
  const [loadError, setLoadError] = useState(null);
  const [language, setLanguage] = useState(languageCode);
  const [pick, setPick] = useState('');
  const [useAi, setUseAi] = useState(false);
  const [lesson, setLesson] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [chosen, setChosen] = useState([]);
  const [saved, setSaved] = useState('');

  const load = () => {
    setLoadError(null);
    Promise.all([lessons(''), stories('')]).then(([c, s]) => {
      setCatalog(c); setMine(s);
      if (!c.languages.some(l => l.code === language)) setLanguage(c.languages[0]?.code);
      setPick(current => current || (c.ready[0] ? `ready:${c.ready[0].id}` : ''));
    }).catch(setLoadError);
  };
  useEffect(load, []);

  if (!catalog) return loadError ? <ErrorState title="Story lessons didn’t load" error={loadError} onRetry={load} /> : <Loading label="Loading stories…" />;

  async function open(event) {
    event?.preventDefault();
    if (!pick) return;
    const [kind, id] = pick.split(':');
    setBusy(true); setError(''); setSaved('');
    try {
      const next = await lessons('', { method: 'POST', body: { language, readyId: kind === 'ready' ? id : null, storyId: kind === 'mine' ? id : null, useAi } });
      setLesson(next); setChosen(next.chunks.map(chunk => chunk.phrase));
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  }

  async function saveCards() {
    setBusy(true); setError('');
    try {
      const cards = await lessons('/cards', { method: 'POST', body: { language: lesson.language, chunks: lesson.chunks.filter(c => chosen.includes(c.phrase)) } });
      setSaved(cards.length ? `${cards.length} cards added to your ${lesson.languageName} deck.` : 'These cards are already in your deck.');
      onCardsSaved?.(lesson.language);
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  }

  const ownStory = pick.startsWith('mine:');
  return <div className="story-lesson">
    <Panel as="form" className="story-lesson-picker" onSubmit={open}>
      <Field as="select" label="Story" value={pick} onChange={e => setPick(e.target.value)}>
        <optgroup label="Ready stories">{catalog.ready.map(s => <option key={s.id} value={`ready:${s.id}`}>{s.title}</option>)}</optgroup>
        {mine.length > 0 && <optgroup label="Your stories">{mine.map(s => <option key={s.id} value={`mine:${s.id}`}>{s.text.slice(0, 48)}…</option>)}</optgroup>}
      </Field>
      <Segmented label="Language" value={language} onChange={setLanguage}
        options={catalog.languages.map(l => ({ id: l.code, label: <><img className="flag" src={`/flags/${l.code}.svg`} alt="" width="22" height="16" />{l.name}</> }))} />
      {ownStory && catalog.aiAvailable && <Choice checked={useAi} onChange={e => setUseAi(e.target.checked)}>Use AI <small>(sends your story to {catalog.sharesWith})</small></Choice>}
      <Button type="submit" disabled={busy || !pick}>{busy ? 'Making…' : 'Make lesson'}</Button>
    </Panel>
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    {lesson?.notice && <Notice>{lesson.notice}</Notice>}
    {lesson?.target && <>
      <Panel className="story-lesson-text">
        <div className="story-lesson-head">
          <span className="eyebrow">{lesson.title} · {lesson.languageName}</span>
          {canSpeak && <Button variant="quiet" aria-label={`Play in ${lesson.languageName}`} onClick={() => speak(lesson.target, lesson.language)}><Icon name="play" size={18} /> Play</Button>}
        </div>
        <p className="story-target" lang={lesson.language}>{lesson.target}</p>
        <p className="story-original">{lesson.original}</p>
      </Panel>

      <Panel className="story-chunks">
        <h3>Key chunks</h3>
        <ul>{lesson.chunks.map(chunk => <li key={chunk.phrase}>
          <label><input type="checkbox" checked={chosen.includes(chunk.phrase)}
            onChange={() => setChosen(current => current.includes(chunk.phrase) ? current.filter(p => p !== chunk.phrase) : [...current, chunk.phrase])} />
            <b lang={lesson.language}>{chunk.phrase}</b> = {chunk.meaning}</label>
          {canSpeak && <button type="button" className="ui-button-quiet icon-only" aria-label={`Play ${chunk.phrase}`} onClick={() => speak(chunk.phrase, lesson.language)}><Icon name="play" size={16} /></button>}
        </li>)}</ul>
        <Button onClick={saveCards} disabled={busy || chosen.length === 0}>Add {chosen.length} to cards</Button>
        {saved && <p className="story-saved" role="status">{saved}</p>}
      </Panel>

      <Retell lesson={lesson} />

      {lesson.exam
        ? <Panel className="story-exam-hint"><Icon name="exam" size={20} /><span>Ready to test it? <b>{lesson.exam.label}</b></span><Button variant="quiet" onClick={() => onExam?.(lesson.exam.examId)}>Open</Button></Panel>
        : <p className="story-exam-hint muted">No {lesson.languageName} exam practice yet.</p>}
    </>}
  </div>;
}

/** Tell the same story again: past, future or about someone else. Write it, then compare. */
function Retell({ lesson }) {
  const modes = RETELL_MODES.filter(mode => lesson.retell?.[mode.id]);
  const [mode, setMode] = useState(modes[0]?.id);
  const [attempt, setAttempt] = useState('');
  const [shown, setShown] = useState(false);
  if (!modes.length) return null;
  const answer = lesson.retell[mode];
  const score = retellScore(attempt, answer);
  return <Panel className="story-retell">
    <h3>Retell</h3>
    <Segmented label="Retell as" value={mode} onChange={next => { setMode(next); setAttempt(''); setShown(false); }} options={modes} />
    <Field as="textarea" label="Your version" rows={3} lang={lesson.language} value={attempt} onChange={e => setAttempt(e.target.value)} />
    <div className="story-retell-actions">
      <Button variant="quiet" onClick={() => setShown(true)}>Compare</Button>
      {attempt && <span className="pill soft">{score}% of the words</span>}
    </div>
    {shown && <div className="story-retell-answer">
      <p lang={lesson.language}>{answer}</p>
      {canSpeak && <Button variant="quiet" aria-label="Play this version" onClick={() => speak(answer, lesson.language)}><Icon name="play" size={16} /> Play</Button>}
      {attempt && missingWords(attempt, answer).length > 0 && <small>Try using: {missingWords(attempt, answer).join(', ')}</small>}
      {lesson.note && <small>{lesson.note}</small>}
    </div>}
  </Panel>;
}

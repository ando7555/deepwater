import React, { useEffect, useState } from 'react';
import { gql } from '../app/http.js';
import { ECHO_LANGUAGES } from '../app/config.js';
import { Button, ErrorState, Loading, Notice, Pill, SectionHeading, Segmented } from '../ui/index.jsx';
import { fileProblem, groupByLevel, statusLabel } from './courseTools.js';
import WritingReview from '../writing/WritingReview.jsx';

const LESSON_FIELDS = 'id languageCode title level topic objective explanation sourceReference reviewStatus ' +
  'exercises { position taskType prompt expectedAnswer acceptedAnswers feedbackCorrect options { key text } } audio { mediaType }';

const SAMPLE = {
  lessons: [{
    languageCode: 'da',
    title: 'Say what you did yesterday',
    level: 'A2 · what happened',
    topic: 'Past tense',
    objective: 'Say three things you did yesterday.',
    explanation: 'Most verbs add -ede or -te in the past: arbejde → arbejdede, spise → spiste.',
    exercises: [
      { taskType: 'SELECT', prompt: 'I går ___ jeg til arbejde.', expectedAnswer: 'A',
        options: [{ key: 'A', text: 'cyklede' }, { key: 'B', text: 'cykler' }],
        feedbackCorrect: 'Yes: i går needs the past, cyklede.', feedbackIncorrect: 'I går (yesterday) needs the past form.' },
      { taskType: 'TEXT', prompt: 'Jeg ___ (spise) morgenmad kl. 7.', expectedAnswer: 'spiste' },
      { taskType: 'TRANSFER', prompt: 'Write three sentences about yesterday.' },
    ],
  }],
};

function sampleHref() {
  return `data:application/json;charset=utf-8,${encodeURIComponent(JSON.stringify(SAMPLE, null, 2))}`;
}

/**
 * The owner's course screen. Three things only: read the lessons of a level, publish the whole level with one
 * click, and add lessons by dropping in a lesson file. No long forms.
 */
export default function CourseManager({ onClose, onChanged }) {
  const [languageCode, setLanguageCode] = useState('da');
  const [lessons, setLessons] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [open, setOpen] = useState('');
  const [busy, setBusy] = useState('');
  const [notice, setNotice] = useState('');
  const [problems, setProblems] = useState([]);

  async function load() {
    setLoadError(null);
    try { setLessons((await gql(`query { teacherLessons { ${LESSON_FIELDS} } }`)).teacherLessons); }
    catch (error) { setLoadError(error); }
  }
  useEffect(() => { load(); }, []);

  async function run(key, action) {
    setBusy(key); setNotice(''); setProblems([]);
    try { setNotice(await action()); await load(); onChanged?.(); }
    catch (error) { setProblems((error.message || 'That did not work.').split('\n').filter(Boolean)); }
    finally { setBusy(''); }
  }

  const publishLevel = level => run(`level-${level.band}`, async () => {
    const result = (await gql('mutation($l:String!,$b:String!){ publishEchoLevel(languageCode:$l, band:$b) { band published } }',
      { l: languageCode, b: level.band })).publishEchoLevel;
    return `${level.band} · ${level.title} is live: ${result.published} ${result.published === 1 ? 'lesson' : 'lessons'} published.`;
  });

  const publishOne = lesson => run(lesson.id, async () => {
    await gql('mutation($id:ID!){ publishEchoLesson(lessonId:$id) { id } }', { id: lesson.id });
    return `“${lesson.title}” is live.`;
  });

  const takeDown = lesson => run(lesson.id, async () => {
    await gql('mutation($id:ID!){ unpublishEchoLesson(lessonId:$id) { id } }', { id: lesson.id });
    return `“${lesson.title}” is taken down. Learners keep their progress.`;
  });

  function addFile(file) {
    const problem = fileProblem(file);
    if (problem) { setNotice(''); setProblems([problem]); return; }
    run('file', async () => {
      const content = await file.text();
      const result = (await gql('mutation($c:String!){ importEchoLessonFile(content:$c) { saved titles } }', { c: content })).importEchoLessonFile;
      return `Added ${result.saved} ${result.saved === 1 ? 'lesson' : 'lessons'} from ${file.name}. Read them below, then publish the level.`;
    });
  }

  const levels = lessons ? groupByLevel(lessons, languageCode) : [];
  const languages = ECHO_LANGUAGES.filter(option => option.course);

  return <section className="course-manager" aria-labelledby="course-manager-title">
    <Button variant="link" className="back-link" onClick={onClose}>← Back to learning</Button>
    <SectionHeading eyebrow="ECHO · COURSE" title="Your course" id="course-manager-title"
      lead="Check handwritten texts, read a level, then publish it with one click. Learners only see what you publish, and you can take any lesson down again."
      action={<Segmented label="Course language" value={languageCode} onChange={code => { setLanguageCode(code); setOpen(''); }}
        options={languages.map(option => ({ id: option.code, label: option.name }))} />} />

    {notice && <Notice tone="good" onDismiss={() => setNotice('')}>{notice}</Notice>}
    {problems.length > 0 && <Notice tone="error" onDismiss={() => setProblems([])}>
      {problems.length === 1 ? problems[0] : <><b>{problems[0]}</b><ul className="course-problems">{problems.slice(1).map(line => <li key={line}>{line}</li>)}</ul></>}
    </Notice>}

    <WritingReview />

    <label className={`course-drop${busy === 'file' ? ' busy' : ''}`}
      onDragOver={event => event.preventDefault()}
      onDrop={event => { event.preventDefault(); addFile(event.dataTransfer.files?.[0]); }}>
      <input type="file" accept=".json,application/json" disabled={busy === 'file'}
        onChange={event => { addFile(event.target.files?.[0]); event.target.value = ''; }} />
      <b>{busy === 'file' ? 'Reading the file…' : 'Add lessons: drop a lesson file here, or choose one'}</b>
      <span>One file can hold one lesson or a whole level. It is checked first: if anything is missing, nothing is saved and you see what to fix.</span>
      <a href={sampleHref()} download="sample-lesson-file.json" onClick={event => event.stopPropagation()}>Download a sample lesson file</a>
    </label>

    {!lessons && (loadError ? <ErrorState title="The course didn’t load" error={loadError} onRetry={load} /> : <Loading label="Loading your course…" />)}

    {lessons && <ol className="course-levels">
      {levels.map((level, index) => <li key={level.band} className="course-level panel">
        <div className="course-level-head">
          <div>
            <p className="eyebrow">STEP {index + 1} · {level.band}</p>
            <h3>{level.title}</h3>
            {level.goal && <p>{level.goal}</p>}
            <small>{level.lessons.length === 0 ? 'No lessons yet.' : `${level.live} of ${level.lessons.length} live`}</small>
          </div>
          <Button disabled={!level.waiting || Boolean(busy)} onClick={() => publishLevel(level)}>
            {busy === `level-${level.band}` ? 'Publishing…' : level.waiting ? `Publish level (${level.waiting})` : level.lessons.length ? 'All live' : 'Publish level'}
          </Button>
        </div>
        {level.lessons.length > 0 && <ul className="course-lessons">
          {level.lessons.map(lesson => <li key={lesson.id}>
            <div className="course-lesson-row">
              <span><b>{lesson.title}</b><small>{(lesson.level.split('·')[1] || '').trim() || lesson.topic} · {lesson.exercises.length} exercises</small></span>
              <Pill tone={lesson.reviewStatus === 'PUBLISHED' ? 'good' : lesson.reviewStatus === 'UNPUBLISHED' ? 'muted' : 'warn'}>{statusLabel(lesson.reviewStatus)}</Pill>
              <Button variant="quiet" aria-expanded={open === lesson.id} onClick={() => setOpen(open === lesson.id ? '' : lesson.id)}>{open === lesson.id ? 'Close' : 'Read'}</Button>
            </div>
            {open === lesson.id && <LessonPreview lesson={lesson} busy={busy === lesson.id}
              onPublish={() => publishOne(lesson)} onTakeDown={() => takeDown(lesson)} />}
          </li>)}
        </ul>}
      </li>)}
    </ol>}
  </section>;
}

/** The whole lesson as the owner needs to check it: explanation, every question and its correct answer. */
export function LessonPreview({ lesson, busy, onPublish, onTakeDown }) {
  return <div className="course-preview">
    <p><b>Goal:</b> {lesson.objective}</p>
    <p className="course-explanation">{lesson.explanation}</p>
    <ol className="course-exercises">
      {lesson.exercises.map(exercise => <li key={exercise.position}>
        <span>{exercise.prompt}</span>
        {exercise.taskType === 'SELECT' && <ul>{exercise.options.map(option => <li key={option.key} className={option.key === exercise.expectedAnswer ? 'right' : ''}>
          {option.text}{option.key === exercise.expectedAnswer && ' ✓'}</li>)}</ul>}
        {exercise.taskType === 'TEXT' && <small>Answer: <b>{exercise.expectedAnswer}</b>{exercise.acceptedAnswers?.length ? ` (also: ${exercise.acceptedAnswers.join(', ')})` : ''}</small>}
        {exercise.taskType === 'TRANSFER' && <small>Own writing. Saved, not marked.</small>}
      </li>)}
    </ol>
    <small className="course-source">Source: {lesson.sourceReference}</small>
    <div className="course-preview-actions">
      {lesson.reviewStatus === 'PUBLISHED'
        ? <Button variant="quiet" disabled={busy} onClick={onTakeDown}>{busy ? 'Taking down…' : 'Take this lesson down'}</Button>
        : <Button variant="quiet" disabled={busy} onClick={onPublish}>{busy ? 'Publishing…' : 'Publish just this lesson'}</Button>}
    </div>
  </div>;
}

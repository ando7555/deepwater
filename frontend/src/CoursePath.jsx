import React from 'react';
import { COURSE_LEVELS, bandOf, levelInfo } from './course/courseTools.js';

const SETTLED = 0.8;

/** "A1 · first sentences" → { band: "A1", stage: "First sentences" }; lessons without a stage share the band. */
export function stageOf(level) {
  const [band, stage] = (level || '').split('·').map(part => part.trim());
  return { band: band || 'Course', stage: stage ? stage[0].toUpperCase() + stage.slice(1) : band || 'Course' };
}

export function lessonState(lesson) {
  if (lesson.due && lesson.attempts > 0) return { id: 'due', label: 'Review ready' };
  if (lesson.mastery >= SETTLED) return { id: 'settled', label: 'Settled' };
  if (lesson.attempts > 0) return { id: 'started', label: `${Math.round(lesson.mastery * 100)}% deep` };
  return { id: 'new', label: 'New' };
}

/**
 * The course as one visible path, grouped by what you can do at each stage ("First words",
 * "First sentences" …). Everything is open: the path suggests an order but locks nothing.
 */
export default function CoursePath({ lessons, currentId, onOpen, languageCode, onExam, examLabel }) {
  const path = lessons.filter(lesson => !lesson.audio);
  if (!path.length) return null;
  const next = path.find(lesson => lessonState(lesson).id === 'due') || path.find(lesson => lesson.mastery < SETTLED) || path[0];
  const stages = [];
  path.forEach(lesson => {
    const { band, stage } = stageOf(lesson.level);
    const last = stages[stages.length - 1];
    if (last && last.stage === stage && last.band === band) last.lessons.push(lesson);
    else stages.push({ band, stage, lessons: [lesson] });
  });
  const current = stages.find(group => group.lessons.includes(next));
  const settled = path.filter(lesson => lesson.mastery >= SETTLED).length;
  // The ladder from basics to the exam: every known level, with how much of it is published and settled.
  const levels = (COURSE_LEVELS[languageCode] || []).map(level => {
    const items = path.filter(lesson => bandOf(lesson.level) === level.band);
    return { ...level, total: items.length, settled: items.filter(lesson => lesson.mastery >= SETTLED).length };
  });
  const currentBand = next ? bandOf(next.level) : '';

  return <section className="course-path panel" aria-labelledby="path-title">
    <div className="path-heading">
      <div><p className="eyebrow">YOUR COURSE</p><h2 id="path-title">{current ? `You’re at: ${current.stage}` : 'Your course'}</h2>
        <p>{settled} of {path.length} lessons settled. Short lessons, about five minutes each. Nothing is locked; the order is a suggestion.</p></div>
      <button type="button" onClick={() => onOpen(next.id)}>{next.attempts ? 'Continue' : 'Start'}: {next.title}</button>
    </div>
    {levels.length > 0 && <ol className="path-levels" aria-label="Levels from basics to the exam">
      {levels.map(level => <li key={level.band} className={`${level.band === currentBand ? 'current' : ''}${level.total && level.settled === level.total ? ' done' : ''}`}
        aria-current={level.band === currentBand ? 'step' : undefined}>
        <b>{level.band}</b><span>{level.title}</span>
        <small>{level.total ? `${level.settled} of ${level.total} settled` : 'Coming soon'}</small>
      </li>)}
    </ol>}
    <ol className="path-stages">
      {stages.map(group => <li key={`${group.band}-${group.stage}`} className="path-stage">
        <span className="stage-name"><b>{group.stage}</b><small>{group.band}{levelInfo(languageCode, group.band).title !== group.band ? ` · ${levelInfo(languageCode, group.band).title}` : ''}</small></span>
        <ol className="path-lessons">
          {group.lessons.map(lesson => {
            const state = lessonState(lesson);
            return <li key={lesson.id}>
              <button type="button" className={`path-lesson ${state.id}${lesson.id === currentId ? ' current' : ''}`}
                aria-current={lesson.id === currentId ? 'step' : undefined} onClick={() => onOpen(lesson.id)}>
                <span className="path-dot" aria-hidden="true" />
                <span className="path-text"><b>{lesson.title}</b><small>{lesson.topic} · {state.label}</small></span>
              </button>
            </li>;
          })}
        </ol>
      </li>)}
    </ol>
    {onExam && <div className="path-exam">
      <span><b>Finish line: the exam.</b> When the levels feel settled, try a full practice test with marks for each part.</span>
      <button type="button" className="ui-button-quiet" onClick={onExam}>Open {examLabel || 'exam practice'}</button>
    </div>}
  </section>;
}

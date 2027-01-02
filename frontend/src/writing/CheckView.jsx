import React from 'react';
import { lengthLabel, markLabel, markedSegments } from './writingTools.js';

/** A checked text, the way a teacher returns it: words and deduction, the text with red-pen marks, missing points, comment. */
export default function CheckView({ check, task, grammar = [] }) {
  const { segments, unplaced } = markedSegments(check.transcript, check.marks);
  return <div className="check-view">
    <div className="check-head">
      <span className="check-score"><b>{check.scorePercent}%</b><small>{check.level ? `about ${check.level}` : 'score'}</small></span>
      <span className="check-length">{lengthLabel(check)}</span>
      <span className="check-by">{check.markedBy === 'TEACHER' ? 'Checked by your teacher' : 'AI check (not yet verified)'}</span>
    </div>
    <p className="check-transcript" aria-label="Your text with corrections">
      {segments.map((segment, index) => segment.mark
        ? <span key={index} className="check-mark" title={`${markLabel(segment.mark.type)}${segment.mark.explanation ? `: ${segment.mark.explanation}` : ''}`}>
            <del>{segment.text}</del><ins>{segment.mark.corrected}</ins></span>
        : <span key={index}>{segment.text}</span>)}
    </p>
    {check.marks?.length > 0 && <ul className="check-marks">
      {check.marks.map((mark, index) => <li key={index}><del>{mark.original}</del> → <ins>{mark.corrected}</ins>
        <small>{markLabel(mark.type)}{mark.explanation ? ` · ${mark.explanation}` : ''}</small>
        {grammar?.[index] && <details className="check-grammar"><summary>Grammar: {grammar[index].name}</summary>
          <p>{grammar[index].rule}</p>
          <small>{grammar[index].lessonTitle ? `Practise it in the lesson “${grammar[index].lessonTitle}”. ` : ''}{grammar[index].how === 'VECTOR' ? 'Matched by AI similarity search.' : 'Matched by words, not by AI.'}</small>
        </details>}</li>)}
    </ul>}
    {unplaced.length > 0 && <small className="check-note">{unplaced.length} correction{unplaced.length === 1 ? '' : 's'} could not be placed in the text; see the list.</small>}
    {check.missingPoints?.length > 0 && <div className="check-missing"><b>Missing from the task</b>
      <ul>{check.missingPoints.map(point => <li key={point}>{point}?</li>)}</ul></div>}
    {check.legibility && <p className="check-legibility">{check.legibility}</p>}
    {check.comment && <p className="check-comment" lang={task?.language}>{check.comment}</p>}
    {check.commentEnglish && check.commentEnglish !== check.comment && <p className="check-comment-en">{check.commentEnglish}</p>}
    {check.criteria && <dl className="check-criteria">
      {[['Task', check.criteria.task], ['Organisation', check.criteria.coherence], ['Vocabulary', check.criteria.vocabulary], ['Grammar', check.criteria.grammar]]
        .map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}/25</dd></div>)}
    </dl>}
  </div>;
}

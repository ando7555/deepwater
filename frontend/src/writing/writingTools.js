// Pure helpers for handwritten writing practice: marking the transcript, length labels, the teacher's draft.

export const MARK_TYPES = [
  { id: 'SPELLING', label: 'Spelling' },
  { id: 'CAPITALS', label: 'Capital letter' },
  { id: 'GRAMMAR', label: 'Grammar' },
  { id: 'WORD', label: 'Word choice' },
  { id: 'PUNCTUATION', label: 'Punctuation' },
  { id: 'OTHER', label: 'Other' },
];

export function markLabel(type) {
  return MARK_TYPES.find(item => item.id === type)?.label || 'Other';
}

/**
 * Splits the transcript into plain text and marked mistakes, like red pen on the page: each mark's original is
 * found in order (first occurrence after the previous mark); marks that cannot be found are listed separately.
 */
export function markedSegments(transcript, marks = []) {
  const text = transcript || '';
  const found = [];
  const unplaced = [];
  for (const mark of marks) {
    if (!mark?.original) continue;
    const from = found.length ? found[found.length - 1].end : 0;
    let index = text.indexOf(mark.original, from);
    if (index < 0) index = text.indexOf(mark.original);
    const overlaps = found.some(item => index < item.end && index + mark.original.length > item.start);
    if (index < 0 || overlaps) { unplaced.push(mark); continue; }
    found.push({ start: index, end: index + mark.original.length, mark });
    found.sort((a, b) => a.start - b.start);
  }
  const segments = [];
  let cursor = 0;
  for (const item of found) {
    if (item.start > cursor) segments.push({ text: text.slice(cursor, item.start) });
    segments.push({ text: text.slice(item.start, item.end), mark: item.mark });
    cursor = item.end;
  }
  if (cursor < text.length) segments.push({ text: text.slice(cursor) });
  return { segments, unplaced };
}

/** "41 words (35–50)"; plus the deduction like the teacher's "−3%". */
export function lengthLabel(check) {
  const range = `${check.minWords}–${check.maxWords}`;
  const words = `${check.words} ${check.words === 1 ? 'word' : 'words'}`;
  return check.penaltyPercent ? `${words} (task: ${range}) · −${check.penaltyPercent}%` : `${words} (task: ${range})`;
}

export function statusLabel(status) {
  return status === 'VERIFIED' ? 'Checked by your teacher' : 'Waiting for your teacher';
}

/** The teacher starts from the AI's check, or from an empty one when the AI could not check. */
export function draftFrom(submission) {
  const base = submission.check || submission.aiCheck;
  return {
    transcript: base?.transcript || '',
    marks: (base?.marks || []).map(mark => ({ ...mark })),
    missingPoints: [...(base?.missingPoints || [])],
    criteria: { task: 0, coherence: 0, vocabulary: 0, grammar: 0, ...(base?.criteria || {}) },
    scorePercent: null,
    level: base?.level || submission.task?.level || '',
    comment: base?.comment || '',
    commentEnglish: base?.commentEnglish || '',
    legibility: base?.legibility || '',
  };
}

/** Same rules as the server (WritingRules): words, deduction, and the percent from four 0-25 criteria. */
export function countWords(text) {
  return (text || '').trim().split(/\s+/).filter(part => /[\p{L}\p{N}]/u.test(part)).length;
}

export function penalty(words, min, max) {
  if (words < min) return Math.min(30, min - words);
  const allowed = max + Math.max(1, Math.floor(max / 10));
  return words > allowed ? Math.min(30, Math.floor((words - allowed + 4) / 5)) : 0;
}

export function draftScore(draft, task) {
  const c = draft.criteria;
  const total = [c.task, c.coherence, c.vocabulary, c.grammar].map(value => Math.max(0, Math.min(25, Number(value) || 0))).reduce((a, b) => a + b, 0);
  const words = countWords(draft.transcript);
  const cut = task ? penalty(words, task.minWords, task.maxWords) : 0;
  return { words, penalty: cut, score: Math.max(0, Math.min(100, total - cut)) };
}

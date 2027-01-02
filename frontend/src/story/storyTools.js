/*
 * "Your story": pure helpers for the composer, the consent switches and the Echo story lesson.
 * Screens read STORY_SHARING (app/config.js) for which products a story can feed.
 */

/** { amber: true, harbor: false, savour: false } -> ['amber']. */
export function sharedWith(consents = {}) {
  return Object.entries(consents).filter(([, on]) => on).map(([id]) => id);
}

/** Flip one product's switch and return the whole consents object the API expects. */
export function toggleConsent(consents = {}, productId) {
  const next = { amber: false, harbor: false, savour: false, ...consents };
  next[productId] = !next[productId];
  return next;
}

/** "MOVED_COUNTRY" -> "Moved country". */
export function signalLabel(code) {
  if (!code) return '';
  const words = String(code).toLowerCase().replace(/_/g, ' ');
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** The chips shown under a story: traits, profession, life event, occasion and style words, in that order. */
export function signalChips(signals) {
  if (!signals) return [];
  const chips = [
    ...(signals.traits || []).map(value => ({ kind: 'trait', label: value })),
    signals.profession && { kind: 'profession', label: signals.profession },
    signals.lifeEvent && { kind: 'event', label: signalLabel(signals.lifeEvent) },
    signals.occasion && { kind: 'occasion', label: signalLabel(signals.occasion) },
    ...(signals.styleWords || []).map(value => ({ kind: 'style', label: value })),
  ];
  return chips.filter(Boolean);
}

/** The retell drill: one entry per way to tell the story again. */
export const RETELL_MODES = [
  { id: 'past', label: 'Past' },
  { id: 'future', label: 'Future' },
  { id: 'thirdPerson', label: 'He / she' },
];

function words(text) {
  return (text || '').toLowerCase().normalize('NFC').match(/[\p{L}']+/gu) || [];
}

/**
 * How close a retelling is to the model answer: the share of the answer's words the learner used, 0-100.
 * A rough guide for practice, not a grade.
 */
export function retellScore(attempt, answer) {
  const target = words(answer);
  if (!target.length) return 0;
  const said = new Set(words(attempt));
  const hit = target.filter(word => said.has(word)).length;
  return Math.round((hit / target.length) * 100);
}

/** The answer's words the learner did not use yet, without repeats, for a gentle hint. */
export function missingWords(attempt, answer, max = 6) {
  const said = new Set(words(attempt));
  const out = [];
  for (const word of words(answer)) if (!said.has(word) && !out.includes(word)) out.push(word);
  return out.slice(0, max);
}

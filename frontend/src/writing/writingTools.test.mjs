import test from 'node:test';
import assert from 'node:assert/strict';
import { countWords, draftFrom, draftScore, lengthLabel, markedSegments, penalty } from './writingTools.js';

test('markedSegments puts each mistake in place, in order, and lists the ones it cannot find', () => {
  const { segments, unplaced } = markedSegments('Biblioteka w krakowie zaprasza na spotkanie w krakowie.', [
    { original: 'krakowie', corrected: 'Krakowie' }, { original: 'krakowie', corrected: 'Krakowie' }, { original: 'xyz', corrected: 'abc' }]);
  assert.equal(segments.filter(s => s.mark).length, 2);
  assert.equal(segments.map(s => s.text).join(''), 'Biblioteka w krakowie zaprasza na spotkanie w krakowie.');
  assert.equal(unplaced.length, 1);
});

test('word count and deduction match the server rules', () => {
  assert.equal(countWords('Droga Pani Aniu! Pozdrowienia z Zakopanego - jesteśmy tu.'), 8);
  assert.equal(penalty(28, 30, 45), 2);
  assert.equal(penalty(70, 35, 50), 3);
  assert.equal(lengthLabel({ words: 28, minWords: 30, maxWords: 45, penaltyPercent: 2 }), '28 words (task: 30–45) · −2%');
});

test('the teacher starts from the AI check and the score follows the criteria minus the deduction', () => {
  const draft = draftFrom({ task: { level: 'B1' }, aiCheck: { transcript: 'a b c', marks: [{ original: 'a', corrected: 'A' }], criteria: { task: 20, coherence: 20, vocabulary: 20, grammar: 20 } } });
  assert.equal(draft.marks.length, 1);
  assert.deepEqual(draftScore(draft, { minWords: 5, maxWords: 10 }), { words: 3, penalty: 2, score: 78 });
  assert.equal(draftFrom({ task: { level: 'A2' } }).transcript, '');
});

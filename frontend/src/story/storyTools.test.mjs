import test from 'node:test';
import assert from 'node:assert/strict';
import { missingWords, retellScore, sharedWith, signalChips, signalLabel, toggleConsent } from './storyTools.js';

test('consents start off and flip one product at a time', () => {
  assert.deepEqual(sharedWith({ amber: false, harbor: false, savour: false }), []);
  const next = toggleConsent({}, 'harbor');
  assert.deepEqual(next, { amber: false, harbor: true, savour: false });
  assert.deepEqual(sharedWith(toggleConsent(next, 'harbor')), []);
});

test('signal chips read in a fixed order with plain labels', () => {
  assert.equal(signalLabel('MOVED_COUNTRY'), 'Moved country');
  const chips = signalChips({ traits: ['ambition'], profession: 'nurse', lifeEvent: 'GRADUATION', occasion: null, styleWords: ['calm'] });
  assert.deepEqual(chips.map(chip => chip.label), ['ambition', 'nurse', 'Graduation', 'calm']);
  assert.deepEqual(signalChips(null), []);
});

test('retell score counts the answer words the learner used, in any language', () => {
  const answer = 'Echaba de menos a mi familia';
  assert.equal(retellScore('echaba de menos a mi familia', answer), 100);
  assert.equal(retellScore('', answer), 0);
  assert.ok(retellScore('Echo de menos a mi familia', answer) > 50);
  assert.deepEqual(missingWords('echo de menos', answer), ['echaba', 'a', 'mi', 'familia']);
  assert.equal(retellScore('Tęskniłem za rodziną', 'Tęskniłem za rodziną.'), 100);
});

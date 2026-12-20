import test from 'node:test';
import assert from 'node:assert/strict';
import { aiLabel, explanationPath, scoreParts, workStyleBadge, workStyleEvidence } from './harborExplain.js';

test('score parts come in a fixed order with their share of the maximum', () => {
  const parts = scoreParts([
    { rule: 'PLACE', points: 15, max: 15, evidence: [] },
    { rule: 'SKILLS', points: 36, max: 60, evidence: ['3 of your skills'] },
    { rule: 'TITLE', points: 0, max: 25, evidence: [] },
  ]);
  assert.deepEqual(parts.map(p => [p.label, p.share]), [['Skills', 60], ['Job title', 0], ['Place', 100]]);
});

test('work style shows a badge only when the posting says something', () => {
  assert.deepEqual(workStyleBadge({ lean: 'AI_CODING' }), ['warn', 'AI-assisted coding']);
  assert.equal(workStyleBadge({ lean: 'NOT_STATED' }), null);
  assert.equal(workStyleBadge(null), null);
  assert.equal(workStyleEvidence({ aiCoding: ['copilot'], strategic: ['roadmap'] }), 'Posting says: “copilot”, “roadmap”');
});

test('AI text is always labelled with who wrote it', () => {
  assert.equal(aiLabel({ used: true, sharesWith: 'Google', model: 'gemini-3.5-flash-lite' }), 'AI · Google gemini-3.5-flash-lite · may be wrong');
  assert.equal(aiLabel({ used: false }), '');
});

test('the explanation path carries the career move and the AI ask', () => {
  assert.equal(explanationPath('sample dk'), '/jobs/sample%20dk/explanation');
  assert.equal(explanationPath('j1', { pivot: 'PRODUCT', ai: true }), '/jobs/j1/explanation?pivot=PRODUCT&ai=true');
  assert.equal(explanationPath('j1', { pivot: 'ANY' }), '/jobs/j1/explanation');
});

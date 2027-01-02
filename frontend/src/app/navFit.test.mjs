import test from 'node:test';
import assert from 'node:assert/strict';
import { firstName, navFit } from './navFit.js';

const items = [{ full: 100, label: 60 }, { full: 90, label: 50 }, { full: 120, label: 80 }];

test('labels show while they fit, then only the open screen keeps its label, then icons only', () => {
  assert.equal(navFit({ available: 400, items, chrome: 10 }), 'full');
  assert.equal(navFit({ available: 320, items, chrome: 10 }), 'full');
  // icons: 10 + 40 + 40 + 40 = 130; active (index 2) adds 80 = 210
  assert.equal(navFit({ available: 250, items, activeIndex: 2, chrome: 10 }), 'active');
  assert.equal(navFit({ available: 200, items, activeIndex: 2, chrome: 10 }), 'icons');
  assert.equal(navFit({ available: 200, items, activeIndex: -1, chrome: 10 }), 'active');
});

test('nothing measured yet means full labels, so the first paint is not icon-only', () => {
  assert.equal(navFit({ available: 0, items }), 'full');
  assert.equal(navFit({ available: 300, items: [] }), 'full');
});

test('first name for the account chip', () => {
  assert.equal(firstName('Andranik Khachatryan'), 'Andranik');
  assert.equal(firstName('  Mia '), 'Mia');
  assert.equal(firstName(null), '');
});

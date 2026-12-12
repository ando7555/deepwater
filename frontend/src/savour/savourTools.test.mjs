import test from 'node:test';
import assert from 'node:assert/strict';
import { groupByCategory, labelOf, lookSummary, parseColours, sourceText, wardrobeGaps } from './savourTools.js';

const categories = [{ id: 'TOP', label: 'Top' }, { id: 'BOTTOM', label: 'Trousers / skirt' }, { id: 'SHOES', label: 'Shoes' }];

test('groups pieces in category order and leaves empty groups out', () => {
  const groups = groupByCategory([{ id: 1, category: 'SHOES' }, { id: 2, category: 'TOP' }], categories);
  assert.deepEqual(groups.map(group => group.id), ['TOP', 'SHOES']);
});

test('labels fall back to the id', () => {
  assert.equal(labelOf(categories, 'TOP'), 'Top');
  assert.equal(labelOf(categories, 'HAT'), 'HAT');
  assert.equal(labelOf(undefined, null), '');
});

test('colours are trimmed, lower-cased and unique', () => {
  assert.deepEqual(parseColours('red, Olive , red,,'), ['red', 'olive']);
  assert.deepEqual(parseColours(''), []);
});

test('a look says what is owned and what to add', () => {
  const summary = lookSummary({ pieces: [{ itemId: 'a', name: 'Shirt' }, { itemId: null, name: 'A warm coat' }] });
  assert.deepEqual(summary, { owned: 1, toAdd: ['A warm coat'] });
});

test('gaps name what is missing for a full outfit', () => {
  assert.deepEqual(wardrobeGaps([]), ['a top', 'trousers or a skirt', 'shoes']);
  assert.deepEqual(wardrobeGaps([{ category: 'DRESS' }, { category: 'SHOES' }]), []);
});

test('the source line is honest about AI', () => {
  assert.match(sourceText('AI', 'Google'), /AI stylist \(Google\)/);
  assert.match(sourceText('RULES'), /own rules/);
});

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

import { dress, shopLinks, shopQuery, wearIn, zoneOf } from './savourTools.js';
import { PERSONA_ZONES, SHOP_LINKS } from '../app/content.js';

test('shop query adds the colour once', () => {
  assert.equal(shopQuery({ name: 'chinos', colour: 'navy' }), 'navy chinos');
  assert.equal(shopQuery({ name: 'Navy  chinos', colour: 'navy' }), 'Navy chinos');
  assert.equal(shopQuery({ category: 'SHOES' }, categories), 'Shoes');
  assert.equal(shopQuery(null), '');
});

test('shop links come from data and encode the search', () => {
  const links = shopLinks({ name: 'linen shirt', colour: 'white' }, SHOP_LINKS, categories);
  assert.equal(links.length, SHOP_LINKS.length);
  assert.ok(links[0].href.includes('q=white%20linen%20shirt'));
  assert.deepEqual(shopLinks({}, SHOP_LINKS, categories), []);
});

test('the persona wears each piece in its zone; a dress covers body and legs', () => {
  assert.equal(zoneOf({ category: 'OUTERWEAR' }, PERSONA_ZONES), 'outer');
  assert.equal(zoneOf({ name: 'belt' }, PERSONA_ZONES), null);
  const worn = dress({ pieces: [{ name: 'dress', category: 'DRESS' }, { name: 'boots', category: 'SHOES' }] }, PERSONA_ZONES);
  assert.equal(worn.body.name, 'dress');
  assert.equal(worn.legs.name, 'dress');
  assert.equal(worn.feet.name, 'boots');
});

test('changing a zone swaps the piece and keeps the rest', () => {
  const look = { key: 'a|b|c', pieces: [
    { itemId: 'a', name: 'shirt', category: 'TOP' }, { itemId: 'b', name: 'jeans', category: 'BOTTOM' }, { itemId: 'c', name: 'trainers', category: 'SHOES' },
  ] };
  const swapped = wearIn(look, 'feet', { itemId: null, name: 'loafers', category: 'SHOES', colour: 'brown' }, PERSONA_ZONES);
  assert.deepEqual(swapped.pieces.map(p => p.name), ['shirt', 'jeans', 'loafers']);
  assert.notEqual(swapped.key, look.key);
  const dressed = wearIn(look, 'body', { name: 'slip dress', category: 'DRESS' }, PERSONA_ZONES);
  assert.deepEqual(dressed.pieces.map(p => p.name), ['trainers', 'slip dress']);
  const back = wearIn(dressed, 'legs', { name: 'skirt', category: 'BOTTOM' }, PERSONA_ZONES);
  assert.deepEqual(back.pieces.map(p => p.name), ['trainers', 'skirt']);
  assert.deepEqual(wearIn(look, 'head', null, PERSONA_ZONES).pieces.length, 3);
});

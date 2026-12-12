import test from 'node:test';
import assert from 'node:assert/strict';
import { TOPICS, newsAge, newsQuery, productName, safeLink, topicLabel } from './newsTools.js';

test('topics start with All and match the server topics', () => {
  assert.deepEqual(TOPICS.map(t => t.id), ['', 'CODING', 'AGENTS', 'MODELS', 'INFRA', 'SECURITY', 'GENERAL']);
  assert.equal(topicLabel('AGENTS'), 'Agents & MCP');
  assert.equal(topicLabel('SOMETHING'), 'General');
  assert.equal(productName('AI_FASHION'), 'AI Fashion');
});

test('news age reads like a person would say it', () => {
  const now = Date.parse('2026-12-12T12:00:00Z');
  assert.equal(newsAge('2026-12-12T11:30:00Z', now), '30 min ago');
  assert.equal(newsAge('2026-12-12T07:00:00Z', now), '5 h ago');
  assert.equal(newsAge('2026-12-11T10:00:00Z', now), 'yesterday');
  assert.equal(newsAge('2026-12-08T12:00:00Z', now), '4 days ago');
  assert.equal(newsAge('not a date', now), '');
});

test('only web links from feeds are opened', () => {
  assert.equal(safeLink('https://github.blog/x'), 'https://github.blog/x');
  assert.equal(safeLink('javascript:alert(1)'), null);
  assert.equal(safeLink(undefined), null);
});

test('the query string carries only what is set', () => {
  assert.equal(newsQuery(), '');
  assert.equal(newsQuery({ topic: 'CODING', limit: 5 }), '?topic=CODING&limit=5');
});

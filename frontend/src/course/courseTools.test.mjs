import test from 'node:test';
import assert from 'node:assert/strict';
import { bandOf, fileProblem, groupByLevel, levelInfo, statusLabel } from './courseTools.js';

test('bandOf reads the level before the dot, like the server', () => {
  assert.equal(bandOf('A1 · first words'), 'A1');
  assert.equal(bandOf('pd3 · exam readiness'), 'PD3');
  assert.equal(bandOf(''), 'OTHER');
});

test('groupByLevel keeps the Danish path order and counts what is waiting and live', () => {
  const lessons = [
    { id: 'b', languageCode: 'da', level: 'B1 · work', reviewStatus: 'DRAFT' },
    { id: 'a', languageCode: 'da', level: 'A1 · first words', reviewStatus: 'PUBLISHED' },
    { id: 'a2', languageCode: 'da', level: 'A1 · first words', reviewStatus: 'UNPUBLISHED' },
    { id: 'old', languageCode: 'da', level: 'A1 · first words', reviewStatus: 'ARCHIVED' },
    { id: 'de', languageCode: 'de', level: 'A1', reviewStatus: 'DRAFT' },
    { id: 'x', languageCode: 'da', level: 'C1 · extra', reviewStatus: 'DRAFT' },
  ];
  const levels = groupByLevel(lessons, 'da');
  assert.deepEqual(levels.map(level => level.band), ['A1', 'A2', 'B1', 'PD3', 'C1']);
  assert.deepEqual(levels[0].lessons.map(lesson => lesson.id), ['a', 'a2']);
  assert.equal(levels[0].live, 1);
  assert.equal(levels[0].waiting, 1);
  assert.equal(levels[1].lessons.length, 0);
  assert.equal(levels[4].title, 'C1');
});

test('levelInfo and statusLabel speak plainly', () => {
  assert.equal(levelInfo('da', 'PD3').title, 'Exam readiness');
  assert.equal(statusLabel('DRAFT'), 'Not published yet');
});

test('fileProblem only lets .json lesson files through', () => {
  assert.equal(fileProblem({ name: 'a2.json', size: 10 }), '');
  assert.match(fileProblem({ name: 'notes.docx', size: 10 }), /\.json/);
  assert.match(fileProblem({ name: 'big.json', size: 900_000 }), /too big/);
});

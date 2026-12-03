import assert from 'node:assert/strict';
import test from 'node:test';
import { countdownText, groupByPhase, percentDone, stateLabel, waitingText } from './harborMove.js';

const plan = {
  phases: [{ id: 'before', title: 'Before' }, { id: 'arrive', title: 'Arrive' }, { id: 'settle', title: 'Settle' }],
  steps: [{ id: 'a', phase: 'before' }, { id: 'b', phase: 'arrive' }, { id: 'c', phase: 'before' }],
  total: 3, done: 1, daysToMove: 10, openBeforeMove: 2,
};

test('groups steps by phase in guide order and drops empty phases', () => {
  const groups = groupByPhase(plan);
  assert.deepEqual(groups.map(g => g.id), ['before', 'arrive']);
  assert.deepEqual(groups[0].steps.map(s => s.id), ['a', 'c']);
});

test('percent done rounds and copes with an empty plan', () => {
  assert.equal(percentDone(plan), 33);
  assert.equal(percentDone({ total: 0, done: 0 }), 0);
});

test('countdown talks about open before-move steps', () => {
  assert.equal(countdownText(plan), '10 days until you move. 2 “before you move” steps are still open.');
  assert.equal(countdownText({ ...plan, daysToMove: 1, openBeforeMove: 1 }), 'You move tomorrow. 1 “before you move” step is still open.');
  assert.equal(countdownText({ ...plan, daysToMove: 0, openBeforeMove: 0 }), 'You move today. Everything for before the move is done.');
  assert.equal(countdownText({ ...plan, daysToMove: -3 }), 'You moved 3 days ago.');
  assert.equal(countdownText({ ...plan, daysToMove: null }), null);
});

test('waiting text names the blocking steps', () => {
  assert.equal(waitingText({ state: 'WAITING', waitingOn: ['Find a home', 'Get CPR'] }), 'First: Find a home, Get CPR');
  assert.equal(waitingText({ state: 'READY', waitingOn: [] }), null);
});

test('a step the person is working on says so', () => {
  assert.equal(stateLabel({ status: 'DOING', state: 'READY' }), 'Working on it');
  assert.equal(stateLabel({ status: 'DOING', state: 'WAITING' }), 'Waiting');
  assert.equal(stateLabel({ status: 'TODO', state: 'READY' }), 'Ready to do');
});

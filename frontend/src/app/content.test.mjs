import test from 'node:test';
import assert from 'node:assert/strict';
import { LIMITS, OPTIONS, TABS, fillLabel, tabsWith } from './content.js';
import { TAB_ICONS } from '../ui/icons.jsx';

test('every tab has a unique id within its screen, a label and an icon', () => {
  for (const [screen, tabs] of Object.entries(TABS)) {
    const ids = tabs.map(tab => tab.id);
    assert.equal(new Set(ids).size, ids.length, screen);
    for (const tab of tabs) {
      assert.ok(tab.label, `${screen}.${tab.id} label`);
      assert.ok(TAB_ICONS[tab.id], `${screen}.${tab.id} has no icon in TAB_ICONS`);
    }
  }
});

test('tabsWith adds badges only where there is a count', () => {
  const tabs = tabsWith('amber', { invitations: 2, discover: 0 });
  assert.equal(tabs.find(tab => tab.id === 'invitations').badge, 2);
  assert.equal(tabs.find(tab => tab.id === 'discover').badge, undefined);
  assert.deepEqual(tabsWith('nothing'), []);
});

test('every drop-down has unique values and a label for each', () => {
  for (const [name, options] of Object.entries(OPTIONS)) {
    const values = options.map(option => option.value);
    assert.equal(new Set(values).size, values.length, name);
    assert.ok(options.every(option => option.label), name);
  }
});

test('fillLabel fills known placeholders and leaves unknown ones', () => {
  assert.equal(fillLabel('I’m new to {language}', { language: 'Danish' }), 'I’m new to Danish');
  assert.equal(fillLabel('Hi {name}', {}), 'Hi {name}');
});

test('limits are positive whole numbers and the password range makes sense', () => {
  for (const [name, value] of Object.entries(LIMITS)) assert.ok(Number.isInteger(value) && value > 0, name);
  assert.ok(LIMITS.passwordMin < LIMITS.passwordMax);
});

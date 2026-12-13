import test from 'node:test';
import assert from 'node:assert/strict';
import { showConfirmNotice } from './emailConfirmation.js';

test('the "we sent a link" notice shows only for unconfirmed users when mail can be sent', () => {
  for (const available of [true, false, undefined]) {
    assert.equal(showConfirmNotice({ emailVerified: 'false' }, available), available === true, `unverified, ${available}`);
    assert.equal(showConfirmNotice({ emailVerified: 'true' }, available), false, `verified, ${available}`);
  }
  assert.equal(showConfirmNotice(null, true), false);
  assert.equal(showConfirmNotice(undefined, true), false);
});

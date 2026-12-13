/*
 * Whether to tell a signed-in person that a confirmation link was emailed. Only when the address is
 * unconfirmed and the server says it can actually send mail; otherwise we would claim a send that never happened.
 */
export function showConfirmNotice(user, available) {
  return user?.emailVerified === 'false' && available === true;
}

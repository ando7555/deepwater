package com.deepwater.platform;

/**
 * What sign-up, sign-in and the Google code exchange return: the session token for {@code Authorization: Bearer}
 * plus who signed in. {@code emailVerified} stays the text "true"/"false" because that is the web app's existing
 * contract (it is stored as-is in the browser).
 */
public record Session(String token, String name, String email, String accountId, String role, String emailVerified) {}

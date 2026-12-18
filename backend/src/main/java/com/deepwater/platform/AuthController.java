package com.deepwater.platform;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    static final String STATE_COOKIE = "dw_oauth_state";
    private static final String LOGIN_ERROR = "login_error";
    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final PlatformService platform;
    private final GoogleAuthService google;
    private final EmailVerificationService verification;
    private final PersonProfileService profiles;

    @Value("${deepwater.frontend.base-url:http://localhost:5173}")
    private String frontendBaseUrl;
    /** The state cookie is only sent to the Google sign-in endpoints. */
    @Value("${deepwater.auth.state-cookie-path:/api/v1/auth/google}")
    private String stateCookiePath;

    public AuthController(
            PlatformService platform,
            GoogleAuthService google,
            EmailVerificationService verification,
            PersonProfileService profiles) {
        this.platform = platform;
        this.google = google;
        this.verification = verification;
        this.profiles = profiles;
    }

    @PostMapping("/register")
    Session register(@RequestBody Credentials body) {
        String phone = profiles.normalizePhone(body.phone());
        var session = platform.register(body.name(), body.email(), body.password());
        profiles.savePhone(session.accountId(), phone);
        verification.sendVerification(session.accountId());
        return session;
    }

    /** Confirms the email address from the link in the verification email. */
    @PostMapping("/verify-email")
    EmailVerified verifyEmail(@RequestBody VerifyRequest body) {
        verification.verify(body.token());
        return new EmailVerified(true);
    }

    /** Whether confirmation emails can be sent at all, so the app never claims a link went out when it did not. */
    @GetMapping("/email-confirmation")
    EmailConfirmation emailConfirmation() {
        return new EmailConfirmation(verification.deliveryAvailable());
    }

    @PostMapping("/verify-email/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resendVerification(@RequestHeader(value = "Authorization", required = false) String authorization) {
        verification.resend(platform.requireAccount(authorization));
    }

    @PostMapping("/login")
    Session login(@RequestBody Credentials body) {
        return platform.login(body.email(), body.password());
    }

    @DeleteMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody DeleteRequest body) {
        platform.deleteAccount(authorization, body.confirmEmail());
    }

    /** Starts Google sign-in; the state is bound to this browser through a short-lived HttpOnly cookie. */
    @GetMapping("/google")
    void googleStart(HttpServletResponse response) throws IOException {
        String state = UUID.randomUUID().toString();
        response.addHeader("Set-Cookie", stateCookie(state, 600).toString());
        response.sendRedirect(google.buildAuthorizationUrl(state));
    }

    /** Google redirects here. The browser is sent back to the frontend with a one-time code, never a session token. */
    @GetMapping("/google/callback")
    void googleCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            HttpServletRequest request,
            HttpServletResponse response)
            throws IOException {
        response.addHeader("Set-Cookie", stateCookie("", 0).toString());
        if (error != null || code == null || !stateMatches(state, request)) {
            frontendRedirect(response, LOGIN_ERROR, error != null ? "cancelled" : "failed");
            return;
        }
        try {
            var user = google.fetchGoogleUser(code);
            if (!user.emailVerified() || user.sub() == null || user.email() == null) {
                frontendRedirect(response, LOGIN_ERROR, "unverified");
                return;
            }
            String accountId = platform.loginOrRegisterWithGoogle(user.sub(), user.email(), user.name());
            frontendRedirect(response, "login_code", platform.issueLoginCode(accountId));
        } catch (Exception ex) {
            log.warn("Google sign-in failed: {}", ex.getMessage());
            frontendRedirect(response, LOGIN_ERROR, "failed");
        }
    }

    /** Exchanges the one-time code from the Google redirect for a normal session. */
    @PostMapping("/google/exchange")
    Session googleExchange(@RequestBody LoginCode body) {
        return platform.redeemLoginCode(body.code());
    }

    /** Sends the reason as JSON ({"detail": ...}) so the sign-in page can show it. */
    private boolean stateMatches(String state, HttpServletRequest request) {
        if (state == null || request.getCookies() == null) return false;
        return Arrays.stream(request.getCookies())
                .filter(c -> STATE_COOKIE.equals(c.getName()))
                .map(Cookie::getValue)
                .anyMatch(v -> MessageDigest.isEqual(
                        v.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8)));
    }

    private ResponseCookie stateCookie(String value, long maxAgeSeconds) {
        // Lax is enough: Google returns to the callback with a top-level GET navigation.
        return ResponseCookie.from(STATE_COOKIE, value)
                .httpOnly(true)
                .secure(google.usesHttps())
                .sameSite("Lax")
                .path(stateCookiePath)
                .maxAge(maxAgeSeconds)
                .build();
    }

    private void frontendRedirect(HttpServletResponse response, String param, String value) throws IOException {
        // The frontend is served from its root; other paths are not routed by the production web server.
        response.sendRedirect(UrlText.withoutTrailingSlashes(frontendBaseUrl) + "/?" + param + "="
                + java.net.URLEncoder.encode(value, StandardCharsets.UTF_8));
    }

    record Credentials(String name, String email, String password, String phone) {}

    record LoginCode(String code) {}

    record DeleteRequest(String confirmEmail) {}

    record VerifyRequest(String token) {}

    record EmailVerified(boolean emailVerified) {}

    record EmailConfirmation(boolean available) {}
}

package com.deepwater.platform.security;

import com.deepwater.platform.PlatformService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Turns a valid {@code Authorization: Bearer <session token>} into a Spring Security authentication. The token is
 * the opaque session id Deepwater issues at sign-in (stored in {@code user_sessions}, revocable by "sign out
 * everywhere"), not a JWT: there is no outside identity provider, and a database lookup makes revocation immediate.
 * A missing, unknown or expired token leaves the request anonymous; the filter chain then decides whether the path
 * needs a sign-in. The account id goes into the logging MDC as {@code accountId}.
 */
class SessionTokenFilter extends OncePerRequestFilter {
    static final String MDC_KEY = "accountId";
    private final PlatformService platform;

    SessionTokenFilter(PlatformService platform) {
        this.platform = platform;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SignedInAccount account = platform.signedInAccount(request.getHeader(HttpHeaders.AUTHORIZATION));
        if (account == null) {
            chain.doFilter(request, response);
            return;
        }
        List<SimpleGrantedAuthority> authorities = account.roles().stream()
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role.name()))
                .toList();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(account, null, authorities);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        MDC.put(MDC_KEY, account.id());
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
            SecurityContextHolder.clearContext();
        }
    }
}

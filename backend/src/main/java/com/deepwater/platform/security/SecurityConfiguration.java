package com.deepwater.platform.security;

import com.deepwater.common.web.RequestIdFilter;
import com.deepwater.platform.PlatformService;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * One place that says which requests need a sign-in, instead of each controller remembering to check.
 * <ul>
 *   <li>Public: sign-up and sign-in ({@code /api/v1/auth/**}), prices, company logos (loaded by {@code <img>}, which
 *       cannot send a token), Amber safety links (the unguessable token is the key), health, GraphQL and MCP (both check per operation and answer in their own protocol).</li>
 *   <li>Every other {@code /api/**} path needs a valid session token; without one the answer is a 401 problem
 *       detail before any controller runs.</li>
 *   <li>Roles are checked with {@code @PreAuthorize} on the endpoint (teacher review, owner workspace). Which rows a
 *       person may see is decided in the services, always scoped to {@code SignedInAccount.id()}.</li>
 * </ul>
 * Stateless: no HTTP session and no cookies for authentication, so CSRF protection is not needed (the Google sign-in
 * state cookie is checked separately in {@code AuthController}).
 */
@Configuration
@EnableMethodSecurity
class SecurityConfiguration {
    @Bean
    SecurityFilterChain api(HttpSecurity http, PlatformService platform, ObjectMapper json) throws Exception {
        return http.cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new SessionTokenFilter(platform), AuthorizationFilter.class)
                .authorizeHttpRequests(requests -> requests
                        // The request was already checked on its first dispatch (streamed answers, error pages).
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**")
                        .permitAll()
                        .requestMatchers("/api/v1/auth/**", "/api/v1/pricing", "/api/v1/pricing/**")
                        .permitAll()
                        .requestMatchers(
                                HttpMethod.GET, "/api/v1/harbor/companies/*/logo", "/api/v1/amber/safety-links/*")
                        .permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**")
                        .permitAll()
                        .requestMatchers("/graphql", "/graphiql", "/graphiql/**", "/mcp")
                        .permitAll()
                        .requestMatchers("/api/**", "/actuator/**")
                        .authenticated()
                        .anyRequest()
                        .permitAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, ex) ->
                                problem(request, response, json, HttpStatus.UNAUTHORIZED, "Sign in to continue."))
                        .accessDeniedHandler((request, response, ex) -> problem(
                                request,
                                response,
                                json,
                                HttpStatus.FORBIDDEN,
                                "Your account does not have access to this.")))
                .build();
    }

    /**
     * Deepwater authenticates only session tokens (in {@link SessionTokenFilter}). This bean also stops Spring Boot
     * from creating a default user with a generated password.
     */
    @Bean
    AuthenticationManager noPasswordAuthentication() {
        return authentication -> {
            throw new ProviderNotFoundException("Deepwater signs in through /api/v1/auth, not Spring Security forms.");
        };
    }

    /** The same RFC 9457 shape as {@code ProblemDetailsAdvice}, written here because these errors happen before MVC. */
    private static void problem(
            jakarta.servlet.http.HttpServletRequest request,
            jakarta.servlet.http.HttpServletResponse response,
            ObjectMapper json,
            HttpStatus status,
            String detail)
            throws java.io.IOException {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("type", "about:blank");
        body.put("title", status.getReasonPhrase());
        body.put("status", status.value());
        body.put("detail", detail);
        body.put("instance", request.getRequestURI());
        String requestId = RequestIdFilter.current();
        if (requestId != null) body.put("requestId", requestId);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), body);
    }
}

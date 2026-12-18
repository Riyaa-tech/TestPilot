package com.testpilot.config;

import com.testpilot.auth.LoginSuccessHandler;
import com.testpilot.github.ActionsOidc;
import com.testpilot.github.GitHubProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;

/**
 * Who may call what. Two separate doors, so one kind of credential can never open the other:
 *
 * <ol>
 *   <li><b>Machine door</b> (the Action and GitHub): selections and results need a GitHub
 *       Actions OIDC token; the webhook is checked by its HMAC signature in the controller.
 *       No sessions, no cookies.</li>
 *   <li><b>People door</b> (the dashboard): "Sign in with GitHub", then a session cookie
 *       (HttpOnly, SameSite=Lax) plus a CSRF token for anything that changes state.
 *       An Actions token here counts for nothing.</li>
 * </ol>
 *
 * <p>Everything not listed is denied ("deny by default", so a forgotten endpoint is never
 * public).
 */
@Configuration
public class SecurityConfig {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SecurityConfig.class);

    /** The machine door. */
    @Bean
    @Order(1)
    SecurityFilterChain actionsChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/api/v1/selections", "/api/v1/runs/*/results", "/api/v1/github/webhook")
            // No browser cookies are used here, so there is nothing for CSRF to steal.
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // Authenticated by its HMAC signature inside the controller, not by a login.
                .requestMatchers(HttpMethod.POST, "/api/v1/github/webhook").permitAll()
                // Called by the TestPilot Action with a GitHub Actions OIDC token.
                .requestMatchers(HttpMethod.POST, "/api/v1/selections", "/api/v1/runs/*/results")
                    .authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(o -> o.jwt(jwt -> { }));
        return http.build();
    }

    /** The people door, and everything else. */
    @Bean
    @Order(2)
    SecurityFilterChain dashboardChain(HttpSecurity http, ClientRegistrationRepository registrations,
                                       LoginSuccessHandler loginSuccess) throws Exception {
        // PKCE: a stolen login code is useless without the secret this browser session holds.
        var authorizationRequests = new DefaultOAuth2AuthorizationRequestResolver(
            registrations, "/oauth2/authorization");
        authorizationRequests.setAuthorizationRequestCustomizer(
            OAuth2AuthorizationRequestCustomizers.withPkce());
        http
            // Cookie "XSRF-TOKEN" → header "X-XSRF-TOKEN" (the usual single-page-app pattern).
            .csrf(csrf -> csrf.spa())
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                .requestMatchers("/api/v1/system/**", "/api/v1/auth/config").permitAll()
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/me", "/api/v1/dashboard/**").authenticated()
                .anyRequest().denyAll())
            .oauth2Login(login -> login
                .loginPage("/")
                .authorizationEndpoint(a -> a.authorizationRequestResolver(onlyIfConfigured(authorizationRequests)))
                .successHandler(loginSuccess)
                .failureHandler((request, response, e) -> {
                    // The OAuth error code only (e.g. "invalid_state_parameter"), never tokens.
                    log.info("Dashboard login failed: {}", e.getMessage());
                    response.sendRedirect("/?login=failed");
                }))
            .logout(logout -> logout
                .logoutUrl("/api/v1/auth/logout")
                .deleteCookies("JSESSIONID")
                .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
            // An API answers 401, never a redirect to a login page.
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        return http.build();
    }

    /**
     * While login isn't configured, "/oauth2/authorization/github" is simply denied (401)
     * instead of failing with a server error.
     */
    private static OAuth2AuthorizationRequestResolver onlyIfConfigured(OAuth2AuthorizationRequestResolver resolver) {
        return new OAuth2AuthorizationRequestResolver() {
            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
                try {
                    return resolver.resolve(request);
                } catch (IllegalArgumentException unknownRegistration) {
                    return null;
                }
            }

            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String registrationId) {
                try {
                    return resolver.resolve(request, registrationId);
                } catch (IllegalArgumentException unknownRegistration) {
                    return null;
                }
            }
        };
    }

    /** Checks Actions tokens against GitHub's published keys (fetched lazily and cached). */
    @Bean
    @ConditionalOnMissingBean
    JwtDecoder actionsTokenDecoder(GitHubProperties github) {
        return ActionsOidc.decoder(github.oidc());
    }

    /**
     * No username/password accounts exist in TestPilot (people log in with GitHub).
     * Declaring an empty user store stops Spring Boot from generating a default password.
     */
    @Bean
    UserDetailsService noLocalUsers() {
        return new InMemoryUserDetailsManager();
    }
}

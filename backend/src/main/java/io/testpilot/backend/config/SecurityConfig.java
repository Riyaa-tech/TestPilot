package io.testpilot.backend.config;

import io.testpilot.backend.user.GitHubLoginHandler;
import io.testpilot.backend.user.SessionLogin;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

import java.util.List;

/**
 * Who may call what.
 *
 * <ul>
 *   <li>Dashboard API ({@code /api/**}): users signed in with GitHub (session cookie). There is no
 *       other way to sign in. Changes need the CSRF token from the {@code XSRF-TOKEN} cookie.</li>
 *   <li>GitHub Action API ({@code /api/actions/**}): no session; the controller checks a GitHub
 *       Actions OIDC token or a project token.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http, TestPilotProperties props, GitHubLoginHandler githubLogin,
                                 SessionLogin sessionLogin) throws Exception {
        http.authorizeHttpRequests(a -> a
                        .requestMatchers("/api/auth/options").permitAll()
                        .requestMatchers("/api/actions/**", "/actuator/health/**", "/error").permitAll()
                        .requestMatchers("/oauth2/**", "/login/oauth2/**").permitAll()
                        .anyRequest().authenticated())
                .csrf(c -> c.spa().ignoringRequestMatchers("/api/actions/**"))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .logout(l -> l.disable());
        if (props.github().loginEnabled()) {
            http.oauth2Login(o -> o
                    // Both callbacks sit under the one callback URL of the OAuth App, because GitHub accepts
                    // only that URL or paths below it: /login/oauth2/code/github and .../github/install.
                    .loginProcessingUrl("/login/oauth2/code/**")
                    .clientRegistrationRepository(registrations(props))
                    .authorizedClientRepository(sessionLogin.clients())
                    .successHandler(githubLogin)
                    .failureHandler((req, res, ex) -> res.sendRedirect(props.frontendUrl() + "/login?error=github")));
        } else {
            LoggerFactory.getLogger(SecurityConfig.class).warn("GITHUB_CLIENT_ID / GITHUB_CLIENT_SECRET are not set: "
                    + "nobody can sign in to the dashboard (the GitHub Action API still works).");
        }
        return http.build();
    }

    static InMemoryClientRegistrationRepository registrations(TestPilotProperties props) {
        return new InMemoryClientRegistrationRepository(
                registration(props, SessionLogin.REGISTRATION, props.github().scopes(), CALLBACK),
                registration(props, SessionLogin.INSTALL_REGISTRATION, props.github().installScopes(),
                        CALLBACK + "/install"));
    }

    /** The callback URL to enter in the GitHub OAuth App: {@code <public address>/login/oauth2/code/github}. */
    static final String CALLBACK = "/login/oauth2/code/github";

    private static ClientRegistration registration(TestPilotProperties props, String id, List<String> scopes,
                                                   String callback) {
        String redirect = (props.publicUrl() == null || props.publicUrl().isBlank()
                ? "{baseUrl}" : props.publicUrl().replaceAll("/+$", "")) + callback;
        String web = props.github().webUrl().replaceAll("/+$", "");
        String api = props.github().apiUrl().replaceAll("/+$", "");
        return CommonOAuth2Provider.GITHUB.getBuilder(id)
                .clientId(props.github().clientId())
                .clientSecret(props.github().clientSecret())
                .scope(scopes)
                .redirectUri(redirect)
                .authorizationUri(web + "/login/oauth/authorize")
                .tokenUri(web + "/login/oauth/access_token")
                .userInfoUri(api + "/user")
                .build();
    }
}

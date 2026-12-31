package io.testpilot.backend.config;

import io.testpilot.backend.user.AppUser;
import io.testpilot.backend.user.GitHubLoginHandler;
import io.testpilot.backend.user.SessionLogin;
import io.testpilot.backend.user.UserRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/**
 * Who may call what.
 *
 * <ul>
 *   <li>Dashboard API ({@code /api/**}): signed-in users (session cookie). Changes need the CSRF
 *       token the dashboard reads from the {@code XSRF-TOKEN} cookie.</li>
 *   <li>GitHub Action API ({@code /api/actions/**}): no session; the controller checks the project
 *       token ({@code Authorization: Bearer tp_...}).</li>
 *   <li>Sign in with GitHub: {@code /oauth2/authorization/github}, only if a GitHub OAuth App is
 *       configured.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http, TestPilotProperties props, GitHubLoginHandler githubLogin,
                                 SessionLogin sessionLogin) throws Exception {
        http.authorizeHttpRequests(a -> a
                        .requestMatchers("/api/auth/register", "/api/auth/login", "/api/auth/options").permitAll()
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
                    .clientRegistrationRepository(registrations(props))
                    .authorizedClientRepository(sessionLogin.clients())
                    .successHandler(githubLogin)
                    .failureHandler((req, res, ex) -> res.sendRedirect(props.frontendUrl() + "/login?error=github")));
        }
        return http.build();
    }

    static InMemoryClientRegistrationRepository registrations(TestPilotProperties props) {
        String redirect = props.publicUrl() == null || props.publicUrl().isBlank()
                ? "{baseUrl}/login/oauth2/code/{registrationId}"
                : props.publicUrl().replaceAll("/+$", "") + "/login/oauth2/code/{registrationId}";
        String web = props.github().webUrl().replaceAll("/+$", "");
        String api = props.github().apiUrl().replaceAll("/+$", "");
        ClientRegistration github = CommonOAuth2Provider.GITHUB.getBuilder(SessionLogin.REGISTRATION)
                .clientId(props.github().clientId())
                .clientSecret(props.github().clientSecret())
                .scope(props.github().scopes())
                .redirectUri(redirect)
                .authorizationUri(web + "/login/oauth/authorize")
                .tokenUri(web + "/login/oauth/access_token")
                .userInfoUri(api + "/user")
                .build();
        return new InMemoryClientRegistrationRepository(github);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetails(UserRepository users) {
        return login -> users.findByLogin(login).filter(u -> u.passwordHash() != null)
                .map(AppUser.class::cast)
                .orElseThrow(() -> new UsernameNotFoundException("unknown user"));
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService details, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(details);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }
}

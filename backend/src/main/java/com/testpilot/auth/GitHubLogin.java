package com.testpilot.auth;

import com.testpilot.github.GitHubProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/** The "Sign in with GitHub" client. Turned off until the client ID and secret are set. */
@Configuration
public class GitHubLogin {

    public static final String REGISTRATION_ID = "github";

    private final ClientRegistration registration;

    public GitHubLogin(GitHubProperties github, LoginProperties login) {
        boolean configured = !github.appClientId().isBlank() && !login.clientSecret().isBlank();
        this.registration = configured
            ? CommonOAuth2Provider.GITHUB.getBuilder(REGISTRATION_ID)
                .clientId(github.appClientId())
                .clientSecret(login.clientSecret())
                // A GitHub App ignores OAuth scopes: its token can do at most what the App
                // may do, and only where the person may do it too.
                .scope(new String[0])
                .authorizationUri(login.githubWebUrl() + "/login/oauth/authorize")
                .tokenUri(login.githubWebUrl() + "/login/oauth/access_token")
                .userInfoUri(github.apiUrl() + "/user")
                .redirectUri(login.redirectUri())
                .build()
            : null;
    }

    /** The sign-in settings, or null while login is off. */
    ClientRegistration registration() {
        return registration;
    }

    public boolean isEnabled() {
        return registration != null;
    }

    @Bean
    ClientRegistrationRepository clientRegistrations() {
        return id -> REGISTRATION_ID.equals(id) ? registration : null;
    }

    /** Holds a person's GitHub token only during login; {@link LoginSuccessHandler} removes it. */
    @Bean
    OAuth2AuthorizedClientService authorizedClients(ClientRegistrationRepository registrations) {
        return new InMemoryOAuth2AuthorizedClientService(registrations);
    }
}

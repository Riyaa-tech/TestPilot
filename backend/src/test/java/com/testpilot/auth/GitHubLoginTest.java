package com.testpilot.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.testpilot.github.GitHubProperties;
import org.junit.jupiter.api.Test;

class GitHubLoginTest {

    private static GitHubProperties github() {
        return new GitHubProperties("secret", null, null, "Iv1.abc", null, null);
    }

    @Test
    void withoutAPublicAddressTheCallbackFollowsEachRequest() {
        var login = new GitHubLogin(github(), new LoginProperties("s", null, null));
        assertThat(login.registration().getRedirectUri()).isEqualTo("{baseUrl}/login/oauth2/code/{registrationId}");
    }

    @Test
    void aDashboardOnAnotherHostGetsItsOwnCallbackAddress() {
        // e.g. the dashboard on Vercel forwarding /login/oauth2 to the backend on another host
        var login = new GitHubLogin(github(), new LoginProperties("s", null, "https://testpilot.vercel.app/"));
        assertThat(login.registration().getRedirectUri())
            .isEqualTo("https://testpilot.vercel.app/login/oauth2/code/{registrationId}");
    }

    @Test
    void aPlainHttpPublicAddressIsRefused() {
        assertThatThrownBy(() -> new LoginProperties("s", null, "http://testpilot.example.com"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

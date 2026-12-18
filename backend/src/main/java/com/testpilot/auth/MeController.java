package com.testpilot.auth;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** "Who am I?" for the dashboard. Also hands the browser its CSRF cookie for logout. */
@RestController
public class MeController {

    private final GitHubLogin login;

    public MeController(GitHubLogin login) {
        this.login = login;
    }

    @GetMapping("/api/v1/me")
    public Map<String, Object> me(@AuthenticationPrincipal OAuth2User user, CsrfToken csrf) {
        csrf.getToken(); // Loading the token writes the XSRF-TOKEN cookie.
        Map<String, Object> me = new LinkedHashMap<>();
        me.put("login", user.getAttribute("login"));
        me.put("avatarUrl", user.getAttribute("avatar_url"));
        return me;
    }

    /** Public: tells the sign-in page whether GitHub login is configured. */
    @GetMapping("/api/v1/auth/config")
    public Map<String, Object> config() {
        return Map.of("loginEnabled", login.isEnabled(),
                      "loginUrl", "/oauth2/authorization/" + GitHubLogin.REGISTRATION_ID);
    }
}

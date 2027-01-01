package io.testpilot.backend.update;

import io.testpilot.backend.config.TestPilotProperties;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

/**
 * Verifies the OIDC token a GitHub Actions job sends instead of a secret. GitHub signs it; it names
 * the repository the job runs for, and the audience the job asked for (TestPilot's address).
 * Example claims: {@code iss=https://token.actions.githubusercontent.com,
 * aud=https://testpilot.example.com, repository=riyaa/shop, sha=8f2f136..., event_name=push}.
 */
@Component
public class GitHubOidc {

    public record Identity(String repository, String sha, String ref) {
    }

    private static final Pattern REPOSITORY = Pattern.compile("^[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}$");

    private final JwtDecoder decoder;
    private final TestPilotProperties props;

    public GitHubOidc(JwtDecoder decoder, TestPilotProperties props) {
        this.decoder = decoder;
        this.props = props;
    }

    /** True if the Authorization value looks like a JWT rather than a project token. */
    public static boolean looksLikeJwt(String token) {
        return token != null && token.chars().filter(c -> c == '.').count() == 2 && token.startsWith("ey");
    }

    public Identity verify(String token) {
        Jwt jwt;
        try {
            jwt = decoder.decode(token);   // signature and expiry
        } catch (JwtException e) {
            throw unauthorized("GitHub OIDC token not valid: " + e.getMessage());
        }
        if (jwt.getIssuer() == null || !props.oidc().issuer().equals(jwt.getIssuer().toString())) {
            throw unauthorized("OIDC token was not issued by GitHub Actions");
        }
        if (jwt.getAudience() == null || !jwt.getAudience().contains(props.serverUrl())) {
            throw unauthorized("OIDC token is for " + jwt.getAudience() + ", not for " + props.serverUrl());
        }
        String repository = jwt.getClaimAsString("repository");
        if (repository == null || !REPOSITORY.matcher(repository).matches()) {
            throw unauthorized("OIDC token names no repository");
        }
        return new Identity(repository, jwt.getClaimAsString("sha"), jwt.getClaimAsString("ref"));
    }

    private static ResponseStatusException unauthorized(String message) {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, message);
    }
}

package com.testpilot.github;

import java.util.List;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Verification of GitHub Actions OIDC tokens.
 *
 * <p>How it works: a workflow with {@code permissions: id-token: write} asks GitHub for a
 * short-lived token with audience "testpilot". GitHub signs it with its own private key. We check
 * the signature with GitHub's published public keys, then the claims below. So no password or
 * API key ever has to be stored in the user's repository.
 */
public final class ActionsOidc {

    /** Claims we read; all are set by GitHub, so a workflow can't choose them. */
    public static final String REPOSITORY_ID = "repository_id";
    public static final String SHA = "sha";
    public static final String RUN_ID = "run_id";
    public static final String RUN_ATTEMPT = "run_attempt";
    public static final String EVENT_NAME = "event_name";
    public static final String REF = "ref";

    private ActionsOidc() {
    }

    /** Decoder for production: keys fetched (and cached) from GitHub's JWKS endpoint. */
    public static NimbusJwtDecoder decoder(GitHubProperties.Oidc oidc) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(oidc.jwksUri())
            .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(validator(oidc));
        return decoder;
    }

    /**
     * The checks every token must pass, besides its signature:
     * <ul>
     *   <li>not expired, not used before its start time (with a small clock skew);</li>
     *   <li>issued by GitHub Actions ({@code iss});</li>
     *   <li>meant for TestPilot ({@code aud}), so a token made for another service, say a cloud
     *       provider, can't be replayed against us;</li>
     *   <li>names a repository by its numeric id and a 40-character commit SHA.</li>
     * </ul>
     */
    public static OAuth2TokenValidator<Jwt> validator(GitHubProperties.Oidc oidc) {
        return new DelegatingOAuth2TokenValidator<>(List.of(
            new JwtTimestampValidator(oidc.clockSkew()),
            new JwtIssuerValidator(oidc.issuer()),
            audience(oidc.audience()),
            new JwtClaimValidator<Object>(REPOSITORY_ID,
                    id -> id != null && String.valueOf(id).matches("\\d{1,19}")),
            new JwtClaimValidator<Object>(SHA,
                    sha -> sha != null && String.valueOf(sha).matches("[0-9a-f]{40}")),
            new JwtClaimValidator<Object>(RUN_ID,
                    id -> id != null && String.valueOf(id).matches("\\d{1,19}"))));
    }

    private static OAuth2TokenValidator<Jwt> audience(String expected) {
        OAuth2Error error = new OAuth2Error("invalid_token", "wrong audience", null);
        return jwt -> jwt.getAudience() != null && jwt.getAudience().contains(expected)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(error);
    }
}

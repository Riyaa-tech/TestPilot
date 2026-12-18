package com.testpilot.github;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Plays GitHub's token service in tests: signs Actions-style OIDC tokens with a local key.
 * The app checks them with the production rules ({@link ActionsOidc#validator}); only the
 * public key comes from here instead of GitHub's JWKS endpoint.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestTokens {

    public static final KeyPair GITHUB_KEY = newKey();
    public static final KeyPair STRANGER_KEY = newKey();

    @Bean
    @Primary
    JwtDecoder testActionsTokenDecoder(GitHubProperties github) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
            .withPublicKey((RSAPublicKey) GITHUB_KEY.getPublic()).build();
        decoder.setJwtValidator(ActionsOidc.validator(github.oidc()));
        return decoder;
    }

    /** A valid token for repository {@code repoId}, run {@code runId}; edit claims as needed. */
    public static String token(long repoId, String sha, long runId,
                               Consumer<JWTClaimsSet.Builder> changes) {
        return sign(GITHUB_KEY, repoId, sha, runId, changes);
    }

    public static String sign(KeyPair key, long repoId, String sha, long runId,
                              Consumer<JWTClaimsSet.Builder> changes) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
            .issuer("https://token.actions.githubusercontent.com")
            .audience("testpilot")
            .subject("repo:demo-org/bank:ref:refs/heads/main")
            .issueTime(Date.from(now)).notBeforeTime(Date.from(now.minusSeconds(5)))
            .expirationTime(Date.from(now.plusSeconds(300)));
        Map.of("repository_id", String.valueOf(repoId), "sha", sha, "run_id", String.valueOf(runId),
               "run_attempt", "1", "event_name", "push", "ref", "refs/heads/main",
               "repository", "demo-org/bank")
            .forEach(claims::claim);
        changes.accept(claims);
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
            jwt.sign(new RSASSASigner(key.getPrivate()));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair newKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

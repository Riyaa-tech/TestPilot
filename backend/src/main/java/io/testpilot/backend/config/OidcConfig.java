package io.testpilot.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@Configuration
public class OidcConfig {

    /**
     * Checks the signature of GitHub Actions OIDC tokens with GitHub's published keys (fetched on
     * first use and cached), and their validity period. Issuer, audience and repository are checked
     * in {@link io.testpilot.backend.update.GitHubOidc}.
     */
    @Bean
    JwtDecoder githubOidcDecoder(TestPilotProperties props) {
        return NimbusJwtDecoder.withJwkSetUri(props.oidc().jwksUrl()).jwsAlgorithm(SignatureAlgorithm.RS256).build();
    }
}

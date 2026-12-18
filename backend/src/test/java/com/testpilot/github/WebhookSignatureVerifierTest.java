package com.testpilot.github;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WebhookSignatureVerifierTest {

    private static final byte[] BODY = "Hello, World!".getBytes(StandardCharsets.UTF_8);

    /** Test vector published in GitHub's "Validating webhook deliveries" guide. */
    @Test
    void matchesGitHubsPublishedExample() {
        var verifier = new WebhookSignatureVerifier("It's a Secret to Everybody");
        String expected = "757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17";

        assertThat(verifier.sign(BODY)).isEqualTo(expected);
        assertThat(verifier.isValid(BODY, "sha256=" + expected)).isTrue();
    }

    @Test
    void rejectsAChangedBodyAWrongSecretAndMalformedHeaders() {
        var verifier = new WebhookSignatureVerifier("secret");
        String good = "sha256=" + verifier.sign(BODY);

        assertThat(verifier.isValid("Hello, World?".getBytes(StandardCharsets.UTF_8), good)).isFalse();
        assertThat(new WebhookSignatureVerifier("other").isValid(BODY, good)).isFalse();
        assertThat(verifier.isValid(BODY, null)).isFalse();
        assertThat(verifier.isValid(BODY, good.substring("sha256=".length()))).isFalse();
        assertThat(verifier.isValid(BODY, good.toUpperCase())).isFalse();
        assertThat(verifier.isValid(BODY, good + "0")).isFalse();
    }

    @Test
    void withoutASecretEveryRequestIsRejected() {
        var verifier = new WebhookSignatureVerifier("");
        String someSignature = "sha256=" + new WebhookSignatureVerifier("x").sign(BODY);

        assertThat(verifier.isConfigured()).isFalse();
        assertThat(verifier.isValid(BODY, someSignature)).isFalse();
    }
}

package com.testpilot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import com.testpilot.shadow.ArchiveSnapshot;
import com.testpilot.shadow.ArchiveSnapshotTest;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubAppClientTest {

    private FakeGitHub github;
    private GitHubAppClient client;

    @BeforeEach
    void setUp() throws Exception {
        github = new FakeGitHub();
        var props = new GitHubProperties("", null, github.url(), "Iv1.testclient",
                FakeGitHub.writePkcs8Pem(TestTokens.GITHUB_KEY).toString(), null);
        client = new GitHubAppClient(props);
    }

    @AfterEach
    void tearDown() {
        github.close();
    }

    @Test
    void appJwtIsSignedByTheAppKeyAndShortLived() throws Exception {
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        SignedJWT jwt = SignedJWT.parse(client.appJwt(now));

        assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) TestTokens.GITHUB_KEY.getPublic()))).isTrue();
        assertThat(jwt.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo("Iv1.testclient");
        Instant issued = jwt.getJWTClaimsSet().getIssueTime().toInstant();
        Instant expires = jwt.getJWTClaimsSet().getExpirationTime().toInstant();
        assertThat(issued).isBefore(now);
        // GitHub rejects App JWTs valid for more than 10 minutes.
        assertThat(Duration.between(issued, expires)).isLessThanOrEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void checkRunUsesATokenNarrowedToOneRepositoryAndOnePermission() {
        client.createCheckRun(77, 500, "demo-org/bank", "a".repeat(40), "success", "All tests ran",
                              "**Decision:** FULL");

        var tokenRequest = github.requests().get(0);
        assertThat(tokenRequest.path()).isEqualTo("/app/installations/77/access_tokens");
        assertThat(tokenRequest.authorization()).startsWith("Bearer ey");
        assertThat(tokenRequest.body()).contains("\"repository_ids\":[500]")
            .contains("\"permissions\":{\"checks\":\"write\"}");

        var checkRun = github.requests().get(1);
        assertThat(checkRun.path()).isEqualTo("/repos/demo-org/bank/check-runs");
        assertThat(checkRun.authorization()).isEqualTo("Bearer " + FakeGitHub.INSTALLATION_TOKEN);
        assertThat(checkRun.body()).contains("\"head_sha\":\"" + "a".repeat(40) + "\"")
            .contains("\"conclusion\":\"success\"").contains("\"name\":\"TestPilot\"");
    }

    @Test
    void installationTokensAreReusedUntilShortlyBeforeTheyExpire() {
        client.installationToken(77, 500, Map.of("checks", "write"));
        client.installationToken(77, 500, Map.of("checks", "write"));
        // A different repository needs its own narrowed token.
        client.installationToken(77, 501, Map.of("checks", "write"));

        assertThat(github.requests()).hasSize(2);
    }

    @Test
    void withoutCredentialsTheClientIsDisabled() {
        var disabled = new GitHubAppClient(new GitHubProperties("", null, github.url(), "", "", null));
        assertThat(disabled.isEnabled()).isFalse();
        assertThatThrownBy(() -> disabled.appJwt(Instant.now())).isInstanceOf(IllegalStateException.class);
    }
    @Test
    void downloadsACommitWithAReadOnlyTokenAndDoesNotForwardItOnTheRedirect() throws Exception {
        String sha = "d".repeat(40);
        github.archives.put(sha, ArchiveSnapshotTest.githubZip(Map.of("src/A.java", "class A {}")));

        var snapshot = client.downloadSnapshot(77, 500, "demo-org/bank", sha,
                                               ArchiveSnapshot.Limits.DEFAULT);

        assertThat(snapshot.readText("src/A.java")).hasValue("class A {}");
        assertThat(github.requests().get(0).body()).contains("\"permissions\":{\"contents\":\"read\"}")
            .contains("\"repository_ids\":[500]");
        var zipball = github.requests().get(1);
        assertThat(zipball.path()).isEqualTo("/repos/demo-org/bank/zipball/" + sha);
        assertThat(zipball.authorization()).isEqualTo("Bearer " + FakeGitHub.INSTALLATION_TOKEN);
        var download = github.requests().get(2);
        assertThat(download.path()).isEqualTo("/download/" + sha + ".zip");
        assertThat(download.authorization()).isNull();
    }

    @Test
    void redirectsToOtherHostsAreRefused() {
        github.redirectHost = "https://evil.example";
        assertThatThrownBy(() -> client.downloadSnapshot(77, 500, "demo-org/bank", "d".repeat(40),
                                                         ArchiveSnapshot.Limits.DEFAULT))
            .isInstanceOf(java.io.IOException.class).hasMessage("redirect to an unexpected host");
        // Only GitHub's real download host (over https) or the API host itself is allowed.
        assertThat(client.allowedDownloadHost(java.net.URI.create("https://codeload.github.com/x"))).isTrue();
        assertThat(client.allowedDownloadHost(java.net.URI.create("http://codeload.github.com/x"))).isFalse();
        assertThat(client.allowedDownloadHost(java.net.URI.create("https://codeload.github.com.evil.example/x")))
            .isFalse();
    }

    @Test
    void findsTheParentOfACommit() {
        github.parents.put("e".repeat(40), "f".repeat(40));

        assertThat(client.parentSha(77, 500, "demo-org/bank", "e".repeat(40))).hasValue("f".repeat(40));
        assertThat(client.parentSha(77, 500, "demo-org/bank", "1".repeat(40))).isEmpty();
    }

    @Test
    void refusesStrangeRepositoryNamesAndShas() {
        assertThatThrownBy(() -> client.parentSha(77, 500, "demo-org/../../admin", "e".repeat(40)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.parentSha(77, 500, "demo-org/bank", "main"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}

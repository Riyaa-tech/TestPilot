package com.testpilot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Signature;
import java.security.interfaces.RSAPrivateCrtKey;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PemKeysTest {

    @Test
    void readsPkcs8Keys() throws Exception {
        String pem = Files.readString(FakeGitHub.writePkcs8Pem(TestTokens.GITHUB_KEY));

        assertThat(PemKeys.readRsaPrivateKey(pem)).isEqualTo(TestTokens.GITHUB_KEY.getPrivate());
    }

    /**
     * GitHub downloads keys in the older PKCS#1 format. Checked against a key made by openssl
     * (an independent tool), so the test doesn't just mirror our own conversion code.
     */
    @Test
    void readsPkcs1KeysAsGitHubDownloadsThem(@TempDir Path dir) throws Exception {
        Path pkcs1 = dir.resolve("app.pem");
        Path pkcs8 = dir.resolve("app8.pem");
        assumeTrue(run("openssl", "genrsa", "-traditional", "-out", pkcs1.toString(), "2048"),
                   "openssl not available");
        assumeTrue(run("openssl", "pkcs8", "-topk8", "-nocrypt", "-in", pkcs1.toString(),
                       "-out", pkcs8.toString()));
        String text = Files.readString(pkcs1);
        assertThat(text).startsWith("-----BEGIN RSA PRIVATE KEY-----");

        var fromPkcs1 = (RSAPrivateCrtKey) PemKeys.readRsaPrivateKey(text);
        var fromPkcs8 = (RSAPrivateCrtKey) PemKeys.readRsaPrivateKey(Files.readString(pkcs8));
        assertThat(fromPkcs1.getModulus()).isEqualTo(fromPkcs8.getModulus());
        assertThat(fromPkcs1.getPrivateExponent()).isEqualTo(fromPkcs8.getPrivateExponent());

        // And it really signs.
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(fromPkcs1);
        signer.update(new byte[] {1, 2, 3});
        assertThat(signer.sign()).hasSize(256);
    }

    @Test
    void rejectsTextWithoutAKey() {
        assertThatThrownBy(() -> PemKeys.readRsaPrivateKey("hello"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static boolean run(String... command) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}

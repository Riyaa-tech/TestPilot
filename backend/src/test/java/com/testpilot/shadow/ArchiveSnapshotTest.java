package com.testpilot.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

public class ArchiveSnapshotTest {

    static final ArchiveSnapshot.Limits SMALL = new ArchiveSnapshot.Limits(1_000_000, 100, 1_000);

    /** Builds a zip like GitHub's: entries in the given order, with the given names. */
    public static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                if (e.getValue() != null) {
                    zip.write(e.getValue());
                }
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    /** A GitHub-style archive of text files under one top folder. */
    public static byte[] githubZip(Map<String, String> files) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("demo-org-bank-abc1234/", null);
        files.forEach((path, text) -> entries.put("demo-org-bank-abc1234/" + path,
                                                   text.getBytes(StandardCharsets.UTF_8)));
        return zip(entries);
    }

    private static ArchiveSnapshot read(byte[] zip, ArchiveSnapshot.Limits limits) throws IOException {
        return ArchiveSnapshot.read(new ByteArrayInputStream(zip), "abc", limits);
    }

    private static Map<String, byte[]> entries(String... namesThenContents) {
        Map<String, byte[]> map = new LinkedHashMap<>();
        for (int i = 0; i < namesThenContents.length; i += 2) {
            map.put(namesThenContents[i], namesThenContents[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return map;
    }

    @Test
    void readsFilesRelativeToTheProjectRoot() throws Exception {
        var snapshot = read(githubZip(Map.of(
            "pom.xml", "<project/>",
            "src/main/java/com/bank/Interest.java", "class Interest {}")), SMALL);

        assertThat(snapshot.paths()).containsExactlyInAnyOrder(
            "pom.xml", "src/main/java/com/bank/Interest.java");
        assertThat(snapshot.readText("src/main/java/com/bank/Interest.java")).hasValue("class Interest {}");
        // Same bytes, same id: lets the analyzer skip unchanged files.
        assertThat(snapshot.contentId("pom.xml")).isEqualTo(
            read(githubZip(Map.of("pom.xml", "<project/>")), SMALL).contentId("pom.xml"));
    }

    @Test
    void pathsThatTryToEscapeAreRejected() {
        for (String evil : new String[] {
            "root/../../etc/passwd", "root//etc/passwd", "root/./x", "root/a\\..\\b", "root/a\u0000b"}) {
            assertThatThrownBy(() -> read(zip(entries(evil, "x")), SMALL))
                .as(evil).isInstanceOf(ArchiveSnapshot.UnsafeArchiveException.class);
        }
        assertThatThrownBy(() -> read(zip(entries("/etc/passwd", "x")), SMALL))
            .isInstanceOf(ArchiveSnapshot.UnsafeArchiveException.class);
        assertThatThrownBy(() -> read(zip(entries("a/x", "1", "b/y", "2")), SMALL))
            .hasMessage("more than one top folder");
    }

    @Test
    void duplicatePathsAreRejected() throws Exception {
        // Java's zip writer refuses duplicates, so patch the second name by hand, as an
        // attacker would: "a/y" becomes "a/x" in its local header.
        byte[] zip = zip(entries("a/x", "1", "a/y", "2"));
        byte[] name = "a/y".getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i + 3 <= zip.length; i++) {
            if (zip[i] == name[0] && zip[i + 1] == name[1] && zip[i + 2] == name[2]) {
                zip[i + 2] = 'x';
            }
        }
        assertThatThrownBy(() -> read(zip, SMALL)).hasMessage("duplicate path");
    }

    @Test
    void zipBombsAreStoppedByCountingRealUnpackedBytes() throws Exception {
        // 5 MB of zeros compresses to a few KB.
        byte[] bomb = zip(Map.of("root/zeros.bin", new byte[5_000_000]));
        assertThat(bomb.length).isLessThan(20_000);

        assertThatThrownBy(() -> read(bomb, SMALL)).hasMessage("archive too large when unpacked");
    }

    @Test
    void tooManyFilesAreRejected() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        for (int i = 0; i < 101; i++) {
            files.put("f" + i + ".txt", "x");
        }
        assertThatThrownBy(() -> read(githubZip(files), SMALL)).hasMessage("too many entries");
    }

    @Test
    void bigFilesKeepOnlyTheirHashAndAreReported() throws Exception {
        var snapshot = read(githubZip(Map.of("Big.java", "x".repeat(2_000), "Small.java", "y")), SMALL);

        assertThat(snapshot.paths()).contains("Big.java");
        assertThat(snapshot.contentId("Big.java")).hasSize(64);
        assertThat(snapshot.readBytes("Big.java")).isEmpty();
        assertThat(snapshot.oversizedPaths()).containsExactly("Big.java");
    }

    @Test
    void emptyOrBrokenArchivesAreRejected() {
        assertThatThrownBy(() -> read(new byte[0], SMALL)).hasMessage("empty archive");
        assertThatThrownBy(() -> read(zip(entries("toplevel.txt", "x")), SMALL))
            .hasMessage("entry outside the top folder");
    }
}

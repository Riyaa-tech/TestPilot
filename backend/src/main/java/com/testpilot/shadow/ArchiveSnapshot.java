package com.testpilot.shadow;

import com.testpilot.analyzer.snapshot.ProjectSnapshot;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The files of one commit, read from GitHub's zip archive <b>in memory only</b>.
 *
 * <p>Safety rules (the archive comes from outside, so it is treated as hostile):
 * <ul>
 *   <li><b>Nothing is written to disk</b>, so a path like {@code ../../etc/passwd} ("zip slip")
 *       has nowhere to go. Such paths are rejected anyway.</li>
 *   <li><b>Zip bombs:</b> the bytes are counted while they are actually unpacked (never trusting
 *       the sizes the archive claims). Over {@link Limits#maxTotalBytes} the read stops.</li>
 *   <li>At most {@link Limits#maxEntries} files; files over {@link Limits#maxFileBytes} keep only
 *       their hash and are listed in {@link #oversizedPaths()}, so an analysis that needs them
 *       can say it is incomplete.</li>
 *   <li>Symbolic links are just small entries here: never followed, never created.</li>
 * </ul>
 * The code is used only for parsing, then dropped. It is never stored or executed.
 */
public final class ArchiveSnapshot implements ProjectSnapshot {

    /** Thrown when an archive breaks a rule; the analysis is skipped (shadow mode only). */
    public static class UnsafeArchiveException extends IOException {
        public UnsafeArchiveException(String message) {
            super(message);
        }
    }

    public record Limits(long maxTotalBytes, int maxEntries, int maxFileBytes) {
        /** Fits typical Java projects; a 2 GB monorepo is skipped, not half-read. */
        public static final Limits DEFAULT = new Limits(512L * 1024 * 1024, 100_000, 2 * 1024 * 1024);
    }

    private final String label;
    private final Map<String, byte[]> bytes;
    private final Map<String, String> contentIds;
    private final Set<String> oversized;

    private ArchiveSnapshot(String label, Map<String, byte[]> bytes, Map<String, String> contentIds,
                            Set<String> oversized) {
        this.label = label;
        this.bytes = bytes;
        this.contentIds = contentIds;
        this.oversized = oversized;
    }

    /**
     * Reads a GitHub zipball. GitHub puts every file under one top folder
     * ({@code owner-repo-sha/}); it is removed so paths start at the project root.
     */
    public static ArchiveSnapshot read(InputStream zip, String label, Limits limits)
            throws IOException {
        Map<String, byte[]> bytes = new HashMap<>();
        Map<String, String> ids = new HashMap<>();
        Set<String> oversized = new TreeSet<>();
        String root = null;
        long total = 0;
        int entries = 0;
        byte[] buffer = new byte[64 * 1024];
        try (ZipInputStream in = new ZipInputStream(zip)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (++entries > limits.maxEntries()) {
                    throw new UnsafeArchiveException("too many entries");
                }
                String name = entry.getName();
                int slash = name.indexOf('/');
                if (slash <= 0) {
                    throw new UnsafeArchiveException("entry outside the top folder");
                }
                String top = name.substring(0, slash);
                if (root == null) {
                    root = top;
                } else if (!root.equals(top)) {
                    throw new UnsafeArchiveException("more than one top folder");
                }
                String path = name.substring(slash + 1);
                if (entry.isDirectory() || path.isEmpty()) {
                    continue;
                }
                checkPath(path);
                MessageDigest sha = sha256();
                ByteArrayOutputStream kept = new ByteArrayOutputStream();
                long size = 0;
                int n;
                while ((n = in.read(buffer)) > 0) {
                    total += n;
                    size += n;
                    if (total > limits.maxTotalBytes()) {
                        throw new UnsafeArchiveException("archive too large when unpacked");
                    }
                    sha.update(buffer, 0, n);
                    if (size <= limits.maxFileBytes()) {
                        kept.write(buffer, 0, n);
                    }
                }
                if (ids.put(path, HexFormat.of().formatHex(sha.digest())) != null) {
                    throw new UnsafeArchiveException("duplicate path");
                }
                if (size <= limits.maxFileBytes()) {
                    bytes.put(path, kept.toByteArray());
                } else {
                    oversized.add(path);
                }
            }
        }
        if (root == null) {
            throw new UnsafeArchiveException("empty archive");
        }
        return new ArchiveSnapshot(label, bytes, ids, Collections.unmodifiableSet(oversized));
    }

    /** Relative, forward slashes, no "..", no control characters. */
    static void checkPath(String path) throws UnsafeArchiveException {
        if (path.startsWith("/") || path.contains("\\") || path.length() > 1024) {
            throw new UnsafeArchiveException("invalid path");
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                throw new UnsafeArchiveException("invalid path");
            }
        }
        for (int i = 0; i < path.length(); i++) {
            if (Character.isISOControl(path.charAt(i))) {
                throw new UnsafeArchiveException("invalid path");
            }
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Files too big to keep: their content is unknown to the analysis. */
    public Set<String> oversizedPaths() {
        return oversized;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public Set<String> paths() {
        return Collections.unmodifiableSet(contentIds.keySet());
    }

    @Override
    public String contentId(String path) {
        return contentIds.get(path);
    }

    @Override
    public Optional<byte[]> readBytes(String path) {
        return Optional.ofNullable(bytes.get(path));
    }
}

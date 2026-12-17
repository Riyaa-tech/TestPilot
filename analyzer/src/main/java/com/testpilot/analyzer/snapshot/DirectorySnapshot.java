package com.testpilot.analyzer.snapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** A project folder on disk. Build output and tool folders are skipped. */
public final class DirectorySnapshot implements ProjectSnapshot {

    private static final Set<String> SKIPPED_DIRS =
        Set.of(".git", "target", "build", "out", "node_modules", ".gradle", ".idea", ".mvn");

    private final Path root;
    private final String label;
    private final Set<String> paths;

    public DirectorySnapshot(Path root, String label) {
        this.root = root.toAbsolutePath().normalize();
        this.label = label;
        this.paths = Collections.unmodifiableSet(scan(this.root));
    }

    private static Set<String> scan(Path root) {
        Set<String> found = new TreeSet<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    boolean skip = !dir.equals(root) && SKIPPED_DIRS.contains(dir.getFileName().toString());
                    return skip ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) {
                        found.add(root.relativize(file).toString().replace('\\', '/'));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot scan " + root, e);
        }
        return found;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public Set<String> paths() {
        return paths;
    }

    @Override
    public String contentId(String path) {
        return readBytes(path).map(ContentIds::sha256).orElse(null);
    }

    @Override
    public Optional<byte[]> readBytes(String path) {
        if (!paths.contains(path)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(root.resolve(path)));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + path, e);
        }
    }
}

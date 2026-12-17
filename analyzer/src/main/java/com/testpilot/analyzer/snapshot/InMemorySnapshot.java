package com.testpilot.analyzer.snapshot;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** A snapshot held in memory. Used by tests, and to build "what if" variants of a snapshot. */
public final class InMemorySnapshot implements ProjectSnapshot {

    private final String label;
    private final Map<String, byte[]> files;

    private InMemorySnapshot(String label, Map<String, byte[]> files) {
        this.label = label;
        this.files = files;
    }

    public static InMemorySnapshot of(String label, Map<String, String> textFiles) {
        Map<String, byte[]> files = new TreeMap<>();
        textFiles.forEach((path, text) -> files.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return new InMemorySnapshot(label, files);
    }

    /** Copies any snapshot into memory. */
    public static InMemorySnapshot copyOf(ProjectSnapshot source, String label) {
        Map<String, byte[]> files = new TreeMap<>();
        for (String path : source.paths()) {
            source.readBytes(path).ifPresent(bytes -> files.put(path, bytes));
        }
        return new InMemorySnapshot(label, files);
    }

    /** Returns a new snapshot with one file added or replaced. */
    public InMemorySnapshot with(String path, String text) {
        Map<String, byte[]> copy = new TreeMap<>(files);
        copy.put(path, text.getBytes(StandardCharsets.UTF_8));
        return new InMemorySnapshot(label, copy);
    }

    /** Returns a new snapshot with one file removed. */
    public InMemorySnapshot without(String path) {
        Map<String, byte[]> copy = new TreeMap<>(files);
        copy.remove(path);
        return new InMemorySnapshot(label, copy);
    }

    /** Returns a new snapshot with a different label. */
    public InMemorySnapshot withLabel(String newLabel) {
        return new InMemorySnapshot(newLabel, files);
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public Set<String> paths() {
        return Collections.unmodifiableSet(files.keySet());
    }

    @Override
    public String contentId(String path) {
        byte[] bytes = files.get(path);
        return bytes == null ? null : ContentIds.sha256(bytes);
    }

    @Override
    public Optional<byte[]> readBytes(String path) {
        return Optional.ofNullable(files.get(path));
    }
}

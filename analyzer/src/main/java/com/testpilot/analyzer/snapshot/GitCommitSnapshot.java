package com.testpilot.analyzer.snapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * The files of a local Git repository at one commit, read directly from Git's object store.
 * Nothing is checked out and nothing is executed.
 */
public final class GitCommitSnapshot implements ProjectSnapshot {

    private final Repository repository;
    private final String commitSha;
    private final Map<String, ObjectId> blobs;

    private GitCommitSnapshot(Repository repository, String commitSha, Map<String, ObjectId> blobs) {
        this.repository = repository;
        this.commitSha = commitSha;
        this.blobs = blobs;
    }

    /**
     * @param revision anything Git understands: a SHA, a branch name, {@code HEAD~1}, ...
     */
    public static GitCommitSnapshot at(Repository repository, String revision) {
        try {
            ObjectId commitId = repository.resolve(revision);
            if (commitId == null) {
                throw new IllegalArgumentException("Unknown revision: " + revision);
            }
            Map<String, ObjectId> blobs = new TreeMap<>();
            try (RevWalk revWalk = new RevWalk(repository)) {
                RevCommit commit = revWalk.parseCommit(commitId);
                try (TreeWalk treeWalk = new TreeWalk(repository)) {
                    treeWalk.addTree(commit.getTree());
                    treeWalk.setRecursive(true);
                    while (treeWalk.next()) {
                        FileMode mode = treeWalk.getFileMode(0);
                        // Regular files only: skip submodules (GITLINK) and symlinks.
                        if (mode == FileMode.REGULAR_FILE || mode == FileMode.EXECUTABLE_FILE) {
                            blobs.put(treeWalk.getPathString(), treeWalk.getObjectId(0));
                        }
                    }
                }
            }
            return new GitCommitSnapshot(repository, commitId.name(), blobs);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read revision " + revision, e);
        }
    }

    public String commitSha() {
        return commitSha;
    }

    @Override
    public String label() {
        return commitSha;
    }

    @Override
    public Set<String> paths() {
        return Collections.unmodifiableSet(blobs.keySet());
    }

    @Override
    public String contentId(String path) {
        ObjectId id = blobs.get(path);
        return id == null ? null : id.name();
    }

    @Override
    public Optional<byte[]> readBytes(String path) {
        ObjectId id = blobs.get(path);
        if (id == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(repository.open(id).getBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + path + " at " + commitSha, e);
        }
    }
}

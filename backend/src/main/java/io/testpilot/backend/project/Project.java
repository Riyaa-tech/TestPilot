package io.testpilot.backend.project;

import java.time.OffsetDateTime;

/** A GitHub repository a user works on. */
public record Project(long id, long ownerId, String name, String repoOwner, String repoName, String defaultBranch,
                      String tokenHint, OffsetDateTime createdAt) {

    public String fullName() {
        return repoOwner + "/" + repoName;
    }
}

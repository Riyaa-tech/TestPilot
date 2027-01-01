package io.testpilot.backend.project;

import java.time.OffsetDateTime;

/**
 * A GitHub repository a user works on. {@code workflowStatus} is COMMITTED or PULL_REQUEST once
 * TestPilot has installed its workflow (null before), with the commit or pull request address.
 */
public record Project(long id, long ownerId, String name, String repoOwner, String repoName, String defaultBranch,
                      String tokenHint, OffsetDateTime createdAt, String workflowStatus, String workflowUrl,
                      OffsetDateTime workflowUpdatedAt) {

    public String fullName() {
        return repoOwner + "/" + repoName;
    }
}

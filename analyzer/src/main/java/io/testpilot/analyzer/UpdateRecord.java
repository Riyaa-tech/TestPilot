package io.testpilot.analyzer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * A code update record, as the TestPilot GitHub Action sends it (schema {@code testpilot.update/v1}).
 *
 * <p>The {@code git} part holds the raw output of git commands, exactly as git prints it, and
 * {@code event} is the GitHub push event payload as GitHub delivers it. {@code files} holds the Java
 * sources of the new version ({@code after}).
 *
 * <p>Example (shortened):
 * <pre>{@code
 * {"schema": "testpilot.update/v1", "repository": "asha/shop", "branch": "main",
 *  "before": "3f1c...", "after": "9ab2...", "event": {"ref": "refs/heads/main", "commits": [...]},
 *  "git": {"log": "9ab2...\u001f3f1c...\u001fAsha\u001f...", "nameStatus": "M\tsrc/main/java/shop/Order.java",
 *          "diff": "diff --git a/... @@ -12 +12 @@ ...", "blame": {"src/main/java/shop/Order.java": "..."}},
 *  "buildTool": "maven", "buildFiles": ["pom.xml"], "files": {"src/main/java/shop/Order.java": "package shop; ..."}}
 * }</pre>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UpdateRecord(
        String schema,
        String repository,
        String branch,
        String before,
        String after,
        Map<String, Object> event,
        Git git,
        String buildTool,
        List<String> buildFiles,
        Map<String, String> files) {

    public static final String SCHEMA = "testpilot.update/v1";

    public UpdateRecord {
        event = event == null ? Map.of() : event;
        git = git == null ? new Git("", "", "", Map.of()) : git;
        buildFiles = buildFiles == null ? List.of() : buildFiles;
        files = files == null ? Map.of() : files;
    }

    /** Raw git output. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Git(String log, String nameStatus, String diff, Map<String, String> blame) {
        public Git {
            log = log == null ? "" : log;
            nameStatus = nameStatus == null ? "" : nameStatus;
            diff = diff == null ? "" : diff;
            blame = blame == null ? Map.of() : blame;
        }
    }
}

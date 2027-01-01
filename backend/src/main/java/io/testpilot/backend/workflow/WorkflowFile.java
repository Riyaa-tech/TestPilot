package io.testpilot.backend.workflow;

import io.testpilot.backend.config.TestPilotProperties;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * The GitHub Actions workflow TestPilot installs in a repository
 * ({@code .github/workflows/testpilot.yml}). It needs no secret: the job asks GitHub for an OIDC
 * token ({@code id-token: write}) that proves which repository it runs for, and TestPilot checks it.
 */
@Component
public class WorkflowFile {

    public static final String PATH = ".github/workflows/testpilot.yml";

    private static final Pattern HTTPS_URL = Pattern.compile("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$");
    private static final Pattern ACTION = Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(/[A-Za-z0-9_./-]+)?@[A-Za-z0-9_./-]+$");
    private static final Pattern VERSION = Pattern.compile("^[0-9][0-9.]{0,9}$");

    private final TestPilotProperties props;

    public WorkflowFile(TestPilotProperties props) {
        this.props = props;
    }

    /** Why a workflow can't be installed with this server's settings, or null if it can. */
    public String problem() {
        if (!HTTPS_URL.matcher(props.serverUrl()).matches()) {
            return "TestPilot's public address (" + props.serverUrl() + ") must be an https:// address that GitHub "
                    + "can reach. Set TESTPILOT_PUBLIC_URL.";
        }
        if (!ACTION.matcher(props.workflow().action()).matches()
                || !VERSION.matcher(props.workflow().javaVersion()).matches()) {
            return "The workflow settings (TESTPILOT_ACTION, TESTPILOT_JAVA_VERSION) are not valid.";
        }
        return null;
    }

    public String content() {
        return """
                # Managed by TestPilot (%s). TestPilot may update this file; edits can be overwritten.
                # On every push, it sends the code update to TestPilot before the tests run, and runs only
                # the test classes TestPilot selects (all of them if TestPilot can't be reached).
                name: TestPilot

                on:
                  push:
                  workflow_dispatch:

                permissions:
                  contents: read
                  id-token: write   # proves to TestPilot which repository this job runs for (no secret needed)

                jobs:
                  tests:
                    name: Selected tests
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                        with:
                          fetch-depth: 0   # TestPilot reads git log, diff and blame of the push
                      - uses: actions/setup-java@v4
                        with:
                          distribution: temurin
                          java-version: "%s"
                      - uses: %s
                        with:
                          server-url: "%s"
                """.formatted(props.serverUrl(), props.workflow().javaVersion(), props.workflow().action(),
                props.serverUrl());
    }
}

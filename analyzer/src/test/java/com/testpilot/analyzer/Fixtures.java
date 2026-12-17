package com.testpilot.analyzer;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.analyzer.snapshot.DirectorySnapshot;
import com.testpilot.analyzer.snapshot.InMemorySnapshot;
import java.nio.file.Path;

/** Access to the hand-made "mini-bank" fixture project and helpers to edit it in memory. */
public final class Fixtures {

    public static final Path BANK_V1 = Path.of("src/test/resources/fixtures/bank-v1");

    private Fixtures() {
    }

    public static InMemorySnapshot bankV1() {
        return InMemorySnapshot.copyOf(new DirectorySnapshot(BANK_V1, "v1"), "v1");
    }

    /** Replaces exactly one occurrence of {@code from} with {@code to} in a file. */
    public static InMemorySnapshot edit(InMemorySnapshot snapshot, String path, String from, String to) {
        String text = snapshot.readText(path).orElseThrow(() -> new AssertionError("No file " + path));
        assertThat(text).as("text to replace in %s", path).contains(from);
        assertThat(text.indexOf(from)).as("replacement must be unique").isEqualTo(text.lastIndexOf(from));
        return snapshot.with(path, text.replace(from, to)).withLabel("v2");
    }

    public static final String ACCOUNT = "src/main/java/com/bank/model/Account.java";
    public static final String MONEY_UTILS = "src/main/java/com/bank/util/MoneyUtils.java";
    public static final String INTEREST_CALCULATOR = "src/main/java/com/bank/service/InterestCalculator.java";
    public static final String STRIPE_GATEWAY = "src/main/java/com/bank/payment/StripeGateway.java";
    public static final String ACCOUNT_CONTROLLER = "src/main/java/com/bank/api/AccountController.java";
    public static final String LOAN_SERVICE_TEST = "src/test/java/com/bank/service/LoanServiceTest.java";
}

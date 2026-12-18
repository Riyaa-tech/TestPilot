package com.testpilot.shadow;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A tiny Java project used as test data: two classes and one test class for each. The "head"
 * version changes only the body of {@code Interest.rate()}, so only {@code InterestTest} is
 * impacted.
 */
public final class BankProject {

    public static final String INTEREST = "src/main/java/com/bank/Interest.java";

    private BankProject() {
    }

    public static Map<String, String> base() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("pom.xml", "<project><modelVersion>4.0.0</modelVersion></project>\n");
        files.put("README.md", "# Bank\n");
        files.put(INTEREST, interest(1));
        files.put("src/main/java/com/bank/Account.java", """
            package com.bank;
            public class Account {
                public int balance() { return 0; }
            }
            """);
        files.put("src/test/java/com/bank/InterestTest.java", """
            package com.bank;
            import org.junit.jupiter.api.Test;
            class InterestTest {
                @Test void rate() { new Interest().rate(); }
            }
            """);
        files.put("src/test/java/com/bank/AccountTest.java", """
            package com.bank;
            import org.junit.jupiter.api.Test;
            class AccountTest {
                @Test void balance() { new Account().balance(); }
            }
            """);
        return files;
    }

    /** The base with one method body changed. */
    public static Map<String, String> head() {
        Map<String, String> files = base();
        files.put(INTEREST, interest(2));
        return files;
    }

    public static String interest(int rate) {
        return """
            package com.bank;
            public class Interest {
                public int rate() { return %d; }
            }
            """.formatted(rate);
    }

    public static byte[] zip(Map<String, String> files) throws IOException {
        return ArchiveSnapshotTest.githubZip(files);
    }
}

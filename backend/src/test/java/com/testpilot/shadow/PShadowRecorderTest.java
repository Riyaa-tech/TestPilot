package com.testpilot.shadow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PShadowRecorderTest {

    @Test
    void nestedClassesCountAsTheirTopLevelClass() {
        assertThat(PShadowRecorder.topLevel("com.bank.LoanTest$WhenLate")).isEqualTo("com.bank.LoanTest");
        assertThat(PShadowRecorder.topLevel("com.bank.LoanTest")).isEqualTo("com.bank.LoanTest");
    }

    @Test
    void everyTestClassIsSentWithItsShortestStaticPath() {
        JsonNode summary = JsonMapper.builder().build().readTree("""
            {"impacted":[{"test":"com.bank.LoanTest$Inner","distance":3,"viaSubtype":true},
                         {"test":"com.bank.LoanTest","distance":1,"viaSubtype":false}]}""");

        List<Map<String, Object>> tests = PShadowRecorder.tests(summary,
            List.of("com.bank.AccountTest", "com.bank.LoanTest"));

        assertThat(tests).hasSize(2);
        assertThat(tests.get(0)).containsEntry("test", "com.bank.AccountTest").containsEntry("distance", null);
        assertThat(tests.get(1)).containsEntry("test", "com.bank.LoanTest").containsEntry("distance", 1)
            .containsEntry("viaSubtype", false);
    }

    @Test
    void historyMergesNestedClassesPerRun() {
        List<Map<String, Object>> merged = PShadowRecorder.merged(List.of(
            new Object[] {1, "com.bank.LoanTest", false, 200L},
            new Object[] {1, "com.bank.LoanTest", true, 300L},
            new Object[] {2, "com.bank.LoanTest", false, 100L}));

        assertThat(merged).hasSize(2);
        assertThat(merged.get(0)).containsEntry("build", 1).containsEntry("outcome", "failed")
            .containsEntry("durationS", 0.5);
        assertThat(merged.get(1)).containsEntry("build", 2).containsEntry("outcome", "passed");
    }
}

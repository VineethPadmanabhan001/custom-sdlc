package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Section 5.3: the child's environment is the whole process environment plus the two variables. */
class ChildEnvironmentTest {

    @Test
    void everyVariableIsKeptInOrderAndTheTwoAreSet() {
        Map<String, String> process = new LinkedHashMap<>();
        process.put("PATH", "C:\\Windows\\system32;C:\\tools");
        process.put("USERPROFILE", "C:\\Users\\developer");
        process.put("HTTPS_PROXY", "http://127.0.0.1:3128");
        process.put("NODE_EXTRA_CA_CERTS", "C:\\certs\\root.pem");
        process.put("EMPTY", "");
        Map<String, String> child = ChildEnvironment.of(process);
        assertThat(child).containsAllEntriesOf(process)
                .containsEntry("COPILOT_TELEMETRY_DISABLED", "true")
                .containsEntry("COPILOT_AUTO_UPDATE", "false")
                .hasSize(process.size() + 2);
        assertThat(List.copyOf(child.keySet())).startsWith("PATH", "USERPROFILE", "HTTPS_PROXY", "NODE_EXTRA_CA_CERTS",
                "EMPTY");
    }

    @Test
    void theTwoWinOverTheProcessValuesWhateverTheCase() {
        Map<String, String> process = new LinkedHashMap<>();
        process.put("COPILOT_TELEMETRY_DISABLED", "false");
        process.put("copilot_auto_update", "true");
        process.put("PATH", "C:\\tools");
        Map<String, String> child = ChildEnvironment.of(process);
        assertThat(child).containsOnly(Map.entry("PATH", "C:\\tools"), Map.entry("COPILOT_TELEMETRY_DISABLED", "true"),
                Map.entry("COPILOT_AUTO_UPDATE", "false"));
    }

    @Test
    void theMapCannotBeChangedAndNoInputGivesTheTwo() {
        Map<String, String> child = ChildEnvironment.of(null);
        assertThat(child).containsOnly(Map.entry("COPILOT_TELEMETRY_DISABLED", "true"),
                Map.entry("COPILOT_AUTO_UPDATE", "false"));
        assertThatThrownBy(() -> child.put("X", "y")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void theCurrentEnvironmentIsCopiedWhole() {
        Map<String, String> process = System.getenv();
        Map<String, String> child = ChildEnvironment.current();
        process.forEach((k, v) -> {
            if (!k.equalsIgnoreCase("COPILOT_TELEMETRY_DISABLED") && !k.equalsIgnoreCase("COPILOT_AUTO_UPDATE")) {
                assertThat(child).containsEntry(k, v);
            }
        });
        assertThat(child).containsEntry("COPILOT_TELEMETRY_DISABLED", "true").containsEntry("COPILOT_AUTO_UPDATE", "false");
    }
}

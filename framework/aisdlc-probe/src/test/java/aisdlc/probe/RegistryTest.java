package aisdlc.probe;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.probe.checks.Checks;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP25: the registry lists checks 1 to 18 with their modes (spec 15.3). */
class RegistryTest {

    private static final Map<String, Mode> MODES = new LinkedHashMap<>();

    static {
        MODES.put("1", Mode.AUTO);
        MODES.put("2", Mode.MODEL_CALLS);
        MODES.put("3", Mode.MODEL_CALLS);
        MODES.put("4", Mode.MODEL_CALLS);
        MODES.put("5", Mode.AUTO);
        MODES.put("6", Mode.MANUAL);
        MODES.put("7", Mode.AUTO);
        MODES.put("8", Mode.AUTO);
        MODES.put("9", Mode.UI);
        MODES.put("10", Mode.AUTO);
        MODES.put("11", Mode.INFO);
        MODES.put("12", Mode.MANUAL);
        MODES.put("13", Mode.MODEL_CALLS);
        MODES.put("14", Mode.MODEL_CALLS);
        MODES.put("15", Mode.MANUAL);
        MODES.put("16", Mode.AUTO);
        MODES.put("17", Mode.AUTO);
        MODES.put("18", Mode.AUTO);
    }

    @Test
    void theRegistryListsChecks1To18InOrderWithTheirModes() {
        List<Probe> all = Checks.all();

        Map<String, Mode> found = new LinkedHashMap<>();
        all.forEach(p -> found.put(p.id(), p.mode()));

        assertThat(new ArrayList<>(found.keySet())).containsExactlyElementsOf(new ArrayList<>(MODES.keySet()));
        assertThat(found).isEqualTo(MODES);
        assertThat(all).allSatisfy(p -> assertThat(p.title()).isNotBlank());
    }

    @Test
    void theKeysEachProbeMayWriteAreTheOnesOfTheSpecTable() {
        Map<String, Set<String>> expected = new LinkedHashMap<>();
        expected.put("1", Set.of("ui.sdk"));
        expected.put("2", Set.of("models.tiers.strong"));
        expected.put("7", Set.of("guards.form"));
        expected.put("9", Set.of("ui.pluginFolders")); // review M8: the plugin-folder fallback, set on a clash
        expected.put("13", Set.of("precheck.inStep"));
        expected.put("16", Set.of("network.route"));
        expected.put("18", Set.of("watch.source"));

        for (Probe p : Checks.all()) {
            assertThat(p.mayWrite()).as("check " + p.id()).isEqualTo(expected.getOrDefault(p.id(), Set.of()));
        }
    }

    @Test
    void everyKeyIsAProbeKeyOfTheConfigurationLayer() {
        List<String> notProbeKeys = new ArrayList<>();
        for (Probe p : Checks.all()) {
            // ui.pluginFolders (review M8) becomes a probe key when aisdlc-core lists it in Config.PROBE_KEYS (not this package's file)
            p.mayWrite().stream().filter(k -> !SettingsFile.isProbeKey(k) && !k.equals("ui.pluginFolders")).forEach(notProbeKeys::add);
        }

        // A-23: check 13's key precheck.inStep became a probe key
        assertThat(notProbeKeys).isEmpty();
        assertThat(Config.PROBE_KEYS).contains("precheck.inStep");
    }

    @Test
    void onlyTheModelCallProbesAndCheck9CostPremiumRequests(@TempDir java.nio.file.Path tmp) {
        ProbeContext ctx = new Fx(tmp).ctx();

        for (Probe p : Checks.all()) {
            if (p.mode() == Mode.MODEL_CALLS || p.id().equals("9")) { // check 9: one request, only with --allow-model-calls
                assertThat(p.modelRuns(ctx)).as("check " + p.id()).isPositive();
            } else {
                assertThat(p.modelRuns(ctx)).as("check " + p.id()).isZero();
            }
        }
    }
}

package aisdlc.probe;

import java.util.List;
import java.util.Map;

/**
 * One line of {@code results.json}: what a probe found, after the runner has checked its settings and redacted its text.
 * {@code settings} are the settings picked and written; {@code withheld} are settings the probe picked that the runner did
 * not write (not a probe key, not declared by the probe, or the finding did not settle anything), each with its reason.
 */
public record CheckResult(String id, String title, Mode mode, Status status, String evidence, Map<String, String> settings,
                          Map<String, String> withheld, List<String> steps) {
}

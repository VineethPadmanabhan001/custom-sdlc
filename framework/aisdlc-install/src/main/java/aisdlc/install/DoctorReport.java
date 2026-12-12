package aisdlc.install;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What {@code doctor} found. It fails (exit 1) when any check is {@code FAIL}. */
public record DoctorReport(List<DoctorCheck> checks) {

    public DoctorReport {
        checks = List.copyOf(checks);
    }

    public boolean failed() {
        return checks.stream().anyMatch(c -> c.status() == DoctorCheck.Status.FAIL);
    }

    public int exitCode() {
        return failed() ? 1 : 0;
    }

    /** The check with this ID, or null. */
    public DoctorCheck check(String id) {
        return checks.stream().filter(c -> c.id().equals(id)).findFirst().orElse(null);
    }

    public String text() {
        StringBuilder sb = new StringBuilder();
        for (DoctorCheck c : checks) {
            sb.append(c.line()).append('\n');
        }
        long fails = checks.stream().filter(c -> c.status() == DoctorCheck.Status.FAIL).count();
        long warns = checks.stream().filter(c -> c.status() == DoctorCheck.Status.WARN).count();
        sb.append("doctor: ").append(fails == 0 ? "OK" : "FAILED").append(" - ").append(fails).append(" failure(s), ")
                .append(warns).append(" warning(s)\n");
        return sb.toString();
    }

    public Map<String, Object> toJson() {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("ok", !failed());
        o.put("checks", checks.stream().map(DoctorCheck::toJson).toList());
        return o;
    }
}

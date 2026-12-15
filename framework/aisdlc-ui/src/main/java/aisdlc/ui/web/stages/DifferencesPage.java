package aisdlc.ui.web.stages;

import aisdlc.contract.Finding;
import aisdlc.contract.FindingsFile;
import aisdlc.engine.Engine;
import java.util.ArrayList;
import java.util.List;

/**
 * Stage 3's work area (UI redesign plan, step 3b; mock-up 15): the differences between the design's mapping table and the
 * pinned contract, from {@code findings.json}, both sides quoted as written.
 *
 * @param ran     true when the comparison has run
 * @param at      when it last ran, or null
 * @param open    how many differences are open
 * @param rows    every difference, in the file's order
 * @param problem why the file cannot be read, or null
 */
public record DifferencesPage(boolean ran, String at, int open, List<Row> rows, String problem) {

    /** One difference. */
    public record Row(String id, String where, String design, String contract, String kind, String status, String message) {
    }

    public static DifferencesPage of(Engine engine, String feature) {
        FindingsFile f;
        try {
            f = FindingsFile.read(engine.paths().findingsJson(feature));
        } catch (RuntimeException e) {
            return new DifferencesPage(false, null, 0, List.of(), "findings.json cannot be read, so the differences do not "
                    + "show here.");
        }
        if (f == null) {
            return new DifferencesPage(false, null, 0, List.of(), null);
        }
        List<Row> rows = new ArrayList<>();
        for (Finding x : f.findings) {
            rows.add(new Row(x.id, x.design == null ? null : x.design.chunk, x.design == null ? null : x.design.text,
                    x.contract == null ? null : x.contract.text, kind(x.kind), x.status, x.message));
        }
        return new DifferencesPage(true, f.generatedAt, (int) f.countByStatus(Finding.OPEN), List.copyOf(rows), null);
    }

    /** The kind in words. */
    static String kind(String kind) {
        return switch (kind == null ? "" : kind) {
            case Finding.MISSING_IN_CONTRACT -> "Not in the contract";
            case Finding.MISSING_IN_DESIGN -> "Not in the design";
            case Finding.TYPE -> "Type";
            case Finding.FORMAT -> "Format";
            case Finding.REQUIRED -> "Required field";
            case Finding.ENUM -> "Allowed value";
            case Finding.PATH -> "Path";
            case Finding.PATCH_CONFLICT -> "A recorded change no longer fits";
            default -> kind == null ? "" : kind;
        };
    }

    /** "6 differences", "1 difference", "No difference". */
    public String title() {
        return rows.isEmpty() ? "No difference" : rows.size() == 1 ? "1 difference" : rows.size() + " differences";
    }
}

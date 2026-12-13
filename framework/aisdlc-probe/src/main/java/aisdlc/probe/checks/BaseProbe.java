package aisdlc.probe.checks;

import aisdlc.probe.Mode;
import aisdlc.probe.Probe;
import java.util.Set;

/** The fixed parts of a probe: its number, title, mode and the settings it may pick. */
abstract class BaseProbe implements Probe {

    private final String id;
    private final String title;
    private final Mode mode;
    private final Set<String> mayWrite;

    BaseProbe(String id, String title, Mode mode, String... mayWrite) {
        this.id = id;
        this.title = title;
        this.mode = mode;
        this.mayWrite = Set.of(mayWrite);
    }

    @Override
    public final String id() {
        return id;
    }

    @Override
    public final String title() {
        return title;
    }

    @Override
    public final Mode mode() {
        return mode;
    }

    @Override
    public final Set<String> mayWrite() {
        return mayWrite;
    }
}

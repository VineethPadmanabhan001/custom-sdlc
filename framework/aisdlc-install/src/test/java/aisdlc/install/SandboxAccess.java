package aisdlc.install;

import java.nio.file.Path;

/** Lets the tests in {@code aisdlc.install.cli} use the package-private {@link Sandbox}. */
public final class SandboxAccess {

    private final Sandbox sb;
    private Sandbox.Kit kit;

    public SandboxAccess(Path root) {
        this.sb = new Sandbox(root);
    }

    public InstallEnvironment env() {
        return sb.env();
    }

    public Path userHomeDir() {
        return sb.userHomeDir;
    }

    public Path dist(String version) {
        return sb.dist(version);
    }

    public String kitUrl() {
        if (kit == null) {
            kit = sb.kit("v1.0.0");
        }
        return kit.url();
    }

    public void healthy() {
        sb.healthy();
    }

    public void breakAutoUpdate() {
        sb.userEnv.set("COPILOT_AUTO_UPDATE", "true");
    }
}

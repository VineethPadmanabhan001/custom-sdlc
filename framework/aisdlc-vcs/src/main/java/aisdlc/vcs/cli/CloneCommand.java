package aisdlc.vcs.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.core.UserHome;
import aisdlc.vcs.AdoLinks;
import aisdlc.vcs.SiblingClone;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code aisdlc clone <repo>} (DD-33, design section 16.3): clones another repo of this repo's Azure DevOps organisation
 * and project, next to this one, for a linked feature (DD-30). The address is this repo's remote with only the repo name
 * changed ({@link AdoLinks#siblingCloneUrl}), so it cannot reach another host. Agents never clone themselves: no agent
 * role has this command on its list, and {@code guard-shell} refuses {@code git clone}.
 */
@Command(name = "clone", description = "Clone another repo of this repo's Azure DevOps project next to this one, for a linked feature.")
public class CloneCommand extends VcsCommand {

    @Parameters(index = "0", paramLabel = "<repo>", description = "The repo's name in the same Azure DevOps project (for many teams, the artifactId).")
    String name;

    @Option(names = "--into", paramLabel = "<folder>", description = "The folder to clone into (default: <parent of this repo>\\<repo>, or <folder>\\<repo> after `aisdlc setup --clone-dir <folder>`).")
    Path into;

    @Override
    protected int run() {
        if (!AdoLinks.validRepoName(name)) {
            throw AisdlcException.usage("'" + name + "' is not a repo name aisdlc clones: use letters, digits, '.', '-' and '_'");
        }
        Path root = repoRoot();
        String remoteName = config().getString("branches.remote", "origin");
        Path target = into == null ? SiblingClone.folderFor(root, name, cloneDir())
                : (into.isAbsolute() ? into : root.resolve(into)).toAbsolutePath().normalize();
        SiblingClone.Result r = SiblingClone.ensure(root, runner(), remoteName, name, target);
        String feature = featureOrNull();
        switch (r.kind()) {
            case CLONED, FOUND -> {
                report(r.url(), target, feature, r.kind() == SiblingClone.Kind.FOUND);
                return 0;
            }
            case NO_REMOTE -> throw AisdlcException.usage("this repo has no remote '" + remoteName + "', so aisdlc cannot "
                    + "tell which Azure DevOps project to clone from");
            case NOT_ADO -> throw AisdlcException.usage("this repo's remote is not an Azure DevOps address, so aisdlc "
                    + "clones nothing. Clone it yourself: git clone <address of " + name + "> <folder>");
            case OTHER_FOLDER -> throw AisdlcException.refused(r.problem() + "; remove it, or clone into another folder with "
                    + "--into <folder>");
            default -> throw AisdlcException.refused("git could not clone " + r.url() + ": " + r.problem() + ". Check that "
                    + "the repo exists in Azure DevOps and that you can open it in the browser; aisdlc creates no repos.");
        }
    }

    /** The developer's folder for clones, from {@code install.json} (D-090); null when there is none. */
    private static Path cloneDir() {
        InstallInfo info = InstallInfo.read(UserHome.fromEnvironment());
        return info == null ? null : info.cloneDirPath();
    }

    private String featureOrNull() {
        try {
            return resolveFeature();
        } catch (AisdlcException e) {
            return null;
        }
    }

    private void report(String url, Path target, String feature, boolean already) {
        String start = "aisdlc start " + (feature == null ? "<feature>" : feature) + " --linked-to " + repoRoot() + "#"
                + (feature == null ? "<feature>" : feature);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("repo", name);
            o.put("url", url);
            o.put("folder", target.toString());
            o.put("cloned", !already);
            o.put("next", java.util.List.of("cd " + target, start));
            printJson(o);
            return;
        }
        println((already ? "Already cloned: " : "Cloned ") + name + (already ? " is in " : " into ") + target + ".");
        println("Next, to start the linked feature there:");
        println("  cd " + target);
        println("  " + start);
    }
}

package aisdlc.lint;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The two folders of what {@code lint-kit} is given. A team kit has {@code team.yaml}, {@code instructions/},
 * {@code templates/} and {@code plugin/}; the platform home has {@code plugin/} too. A plugin folder has
 * {@code plugin.json}, {@code skills/} and {@code agents/}. From slice 2 a kit may hold {@code knowledge/} beside
 * {@code plugin/} (design section 14.4.7); a knowledge-only repo has {@code knowledge/} and no plugin at all.
 *
 * @param kitRoot    the folder that was given; {@code team.yaml} and {@code lint-budget.json} are looked for here
 * @param pluginRoot {@code kitRoot/plugin} when that is a folder, else {@code kitRoot}
 */
public record KitLayout(Path kitRoot, Path pluginRoot) {

    public static final String BUDGET_FILE = "lint-budget.json";
    /** The microskills' folder, at the kit's root (DD-28). */
    public static final String KNOWLEDGE_DIR = "knowledge";

    public static KitLayout of(Path dir) {
        Path root = dir.toAbsolutePath().normalize();
        Path plugin = root.resolve("plugin");
        return new KitLayout(root, Files.isDirectory(plugin) ? plugin : root);
    }

    /** The budget file: in the kit root, else in the plugin folder, else the kit root's (to be created). */
    public Path budgetFile() {
        Path inKit = kitRoot.resolve(BUDGET_FILE);
        if (Files.isRegularFile(inKit)) {
            return inKit;
        }
        Path inPlugin = pluginRoot.resolve(BUDGET_FILE);
        return Files.isRegularFile(inPlugin) ? inPlugin : inKit;
    }

    /** {@code <kit root>/knowledge}: the microskills (DD-28). */
    public Path knowledgeRoot() {
        return kitRoot.resolve(KNOWLEDGE_DIR);
    }

    /**
     * True for a knowledge-only repo: {@code knowledge/} at the root, and no {@code plugin/} folder and no
     * {@code plugin.json}. Only the knowledge rules apply to it.
     */
    public boolean knowledgeOnly() {
        return Files.isDirectory(knowledgeRoot()) && pluginRoot.equals(kitRoot)
                && !Files.isRegularFile(kitRoot.resolve("plugin.json"));
    }
}

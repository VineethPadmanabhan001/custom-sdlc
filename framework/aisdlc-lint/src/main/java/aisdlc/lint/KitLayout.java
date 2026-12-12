package aisdlc.lint;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The two folders of what {@code lint-kit} is given. A team kit has {@code team.yaml}, {@code instructions/},
 * {@code templates/} and {@code plugin/}; the platform home has {@code plugin/} too. A plugin folder has
 * {@code plugin.json}, {@code skills/} and {@code agents/}.
 *
 * @param kitRoot    the folder that was given; {@code team.yaml} and {@code lint-budget.json} are looked for here
 * @param pluginRoot {@code kitRoot/plugin} when that is a folder, else {@code kitRoot}
 */
public record KitLayout(Path kitRoot, Path pluginRoot) {

    public static final String BUDGET_FILE = "lint-budget.json";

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
}

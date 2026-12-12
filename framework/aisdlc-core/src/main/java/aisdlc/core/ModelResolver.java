package aisdlc.core;

import java.util.Map;
import java.util.Optional;

/**
 * Resolves the model an agent runs on (D-058).
 *
 * <p>The platform level maps each agent to a tier ({@code models.agents}) and each tier to a model ID
 * ({@code models.tiers}). Both keys are platform-only. The same mapping is written into the agent files when the
 * plugin is installed ({@link PluginRenderer}), so the CLI, which reads the agent file, and the jar, which uses this
 * class, always name the same model (D-001).
 */
public final class ModelResolver {

    private final Map<String, Object> tiers;
    private final Map<String, Object> agents;

    public ModelResolver(Config config) {
        this(config.getMap("models.tiers"), config.getMap("models.agents"));
    }

    ModelResolver(Map<String, Object> tiers, Map<String, Object> agents) {
        this.tiers = tiers == null ? Map.of() : tiers;
        this.agents = agents == null ? Map.of() : agents;
    }

    /**
     * The configured model for an agent, if the platform maps it.
     *
     * @param agentName the agent's name, with or without its plugin prefix ({@code aisdlc:griller} or {@code griller})
     */
    public Optional<String> configured(String agentName) {
        String bare = bareName(agentName);
        Object tier = agents.get(bare);
        if (tier == null) {
            return Optional.empty();
        }
        Object model = tiers.get(String.valueOf(tier));
        if (model == null || String.valueOf(model).isBlank()) {
            throw AisdlcException.usage("models.agents." + bare + " names tier '" + tier
                    + "', but models.tiers has no model for it");
        }
        return Optional.of(String.valueOf(model).trim());
    }

    /** The configured model, or the agent file's own {@code model} when the platform does not map the agent. */
    public String resolve(String agentName, String agentFileModel) {
        return configured(agentName).orElse(agentFileModel);
    }

    static String bareName(String agentName) {
        if (agentName == null || agentName.isBlank()) {
            throw AisdlcException.usage("agent name is empty");
        }
        int colon = agentName.lastIndexOf(':');
        return colon >= 0 ? agentName.substring(colon + 1) : agentName;
    }
}

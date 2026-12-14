package aisdlc.evals.build;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The key of the build eval ({@code expect.yaml}): the feature and branch names, the trailers an agent task commit must
 * carry, the five deviations with their sides and owners, and what the effective contract must hold. It lives outside
 * the eval workspace.
 */
public final class BuildKey {

    /** One deviation of the sample (C1 to C5) as the seeded fixtures decided it. */
    public record Deviation(String id, String caseId, String title, String side, String owner, boolean patch) {
    }

    /** One check of the effective contract. {@code op} is contains, notContains, present, absent or equals. */
    public record EffectiveCheck(String caseId, String pointer, String op, String value) {
    }

    private static final List<String> OPS = List.of("contains", "notContains", "present", "absent", "equals");

    public final String feature;
    public final String baseBranch;
    public final String branchPrefix;
    public final String contractName;
    public final String tool;
    public final List<String> agents;
    /** The tier model(s) the model trailer may name (m13). */
    public final List<String> models;
    public final List<Deviation> deviations;
    public final List<EffectiveCheck> effective;

    private BuildKey(String feature, String baseBranch, String branchPrefix, String contractName, String tool,
                     List<String> agents, List<String> models, List<Deviation> deviations, List<EffectiveCheck> effective) {
        this.feature = feature;
        this.baseBranch = baseBranch;
        this.branchPrefix = branchPrefix;
        this.contractName = contractName;
        this.tool = tool;
        this.agents = agents;
        this.models = models;
        this.deviations = deviations;
        this.effective = effective;
    }

    public static BuildKey load(Path file) {
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("the key file does not exist: " + file);
        }
        JsonNode root = Json.readYamlTree(file);
        if (root == null || !root.isObject()) {
            throw AisdlcException.usage(file + " must hold a map at the top level");
        }
        String feature = text(root, "feature", file);
        Feature.require(feature);
        String base = text(root, "baseBranch", file);
        String prefix = text(root, "branchPrefix", file);
        String contract = text(root, "contractName", file);
        JsonNode trailers = root.path("trailers");
        String tool = text(trailers, "tool", file);
        List<String> agents = new ArrayList<>();
        for (JsonNode a : trailers.path("agents")) {
            agents.add(a.asText());
        }
        if (agents.isEmpty()) {
            throw AisdlcException.usage(file + ": trailers.agents is empty");
        }
        List<String> models = new ArrayList<>();
        for (JsonNode m : trailers.path("models")) {
            models.add(m.asText());
        }
        if (models.isEmpty()) {
            throw AisdlcException.usage(file + ": trailers.models is empty (the tier model the model trailer must name)");
        }
        List<Deviation> deviations = new ArrayList<>();
        for (JsonNode d : root.path("deviations")) {
            deviations.add(new Deviation(text(d, "id", file), d.path("case").asText(""), d.path("title").asText(""),
                    text(d, "side", file), text(d, "owner", file), d.path("patch").asBoolean(false)));
        }
        if (deviations.isEmpty()) {
            throw AisdlcException.usage(file + ": deviations is empty");
        }
        List<EffectiveCheck> effective = new ArrayList<>();
        for (JsonNode e : root.path("effective")) {
            String pointer = text(e, "pointer", file);
            String found = null;
            String value = null;
            for (String op : OPS) {
                if (e.has(op)) {
                    if (found != null) {
                        throw AisdlcException.usage(file + ": effective check for " + pointer + " has two operations");
                    }
                    found = op;
                    value = e.get(op).asText();
                }
            }
            if (found == null) {
                throw AisdlcException.usage(file + ": effective check for " + pointer + " has none of " + OPS);
            }
            effective.add(new EffectiveCheck(e.path("case").asText(""), pointer, found, value));
        }
        return new BuildKey(feature, base, prefix, contract, tool, agents, models, deviations, effective);
    }

    /** The same key with other tier models (grade-build {@code --model}). */
    public BuildKey withModels(List<String> other) {
        return new BuildKey(feature, baseBranch, branchPrefix, contractName, tool, agents, List.copyOf(other), deviations, effective);
    }

    private static String text(JsonNode node, String name, Path file) {
        String v = node.path(name).asText("");
        if (v.isBlank()) {
            throw AisdlcException.usage(file + ": '" + name + "' is missing");
        }
        return v;
    }

    public String planBranch() {
        return branchPrefix + "/" + feature + "/plan";
    }

    public String phaseBranch(int n) {
        return branchPrefix + "/" + feature + "/p" + n;
    }

    /** The branch of stack position {@code n}: 0 is the plan branch, 1 is p1. */
    public String branch(int n) {
        return n == 0 ? planBranch() : phaseBranch(n);
    }

    public String shortName(int n) {
        return n == 0 ? "plan" : "p" + n;
    }

    public String effectiveFile() {
        return "docs/aisdlc/contract/" + contractName + ".effective.yaml";
    }

    public String featurePath(String name) {
        return "docs/aisdlc/" + feature + "/" + name;
    }
}

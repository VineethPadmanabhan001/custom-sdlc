package aisdlc.contract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares the design's final API mapping with the response schema of one contract operation and returns the
 * differences as findings without IDs. Names, types, formats, mandatory against {@code required}, and enum values.
 */
final class ContractComparer {

    private static final Set<String> MONEY_WORDS = Set.of("amount", "price", "cost", "total", "balance", "fee", "charge",
            "tax", "sum");
    private static final Set<String> GENERIC_WORDS = Set.of("id", "code", "number", "no", "name", "type", "status", "value", "key");
    private static final Set<String> BINARY_FLOAT_FORMATS = Set.of("float", "double");
    private static final Pattern WORDS = Pattern.compile("[A-Z]?[a-z0-9]+|[A-Z]+(?![a-z])");

    private ContractComparer() {
    }

    static List<Finding> compare(DesignFields.Table design, OpenApiModel.Operation operation, OpenApiModel.Response response) {
        List<Finding> out = new ArrayList<>();
        OpenApiModel.Schema root = response.schema();
        List<OpenApiModel.Flat> flat = OpenApiModel.flatten(root);
        Map<String, OpenApiModel.Flat> contractByPath = new LinkedHashMap<>();
        for (OpenApiModel.Flat f : flat) {
            contractByPath.put(f.path(), f);
        }
        Set<String> matched = new LinkedHashSet<>();
        List<DesignFields.Field> unmatchedDesign = new ArrayList<>();

        pathFindings(design, operation, out);

        for (DesignFields.Field field : design.fields()) {
            OpenApiModel.Flat leaf = find(contractByPath, field.path());
            if (leaf == null) {
                unmatchedDesign.add(field);
                continue;
            }
            matched.add(leaf.path());
            compareField(field, leaf, out);
        }
        List<OpenApiModel.Flat> unmatchedContract = new ArrayList<>();
        for (OpenApiModel.Flat f : flat) {
            if (f.leaf() && !matched.contains(f.path())) {
                unmatchedContract.add(f);
            }
        }
        for (DesignFields.Field field : unmatchedDesign) {
            out.add(missingInContract(field, root, contractByPath, unmatchedContract));
        }
        for (OpenApiModel.Flat f : unmatchedContract) {
            out.add(missingInDesign(design, f, unmatchedDesign));
        }
        return out;
    }

    /** A design path {@code a.b} matches the contract path {@code a.b} or {@code a.b[]}. */
    private static OpenApiModel.Flat find(Map<String, OpenApiModel.Flat> byPath, String path) {
        OpenApiModel.Flat f = byPath.get(path);
        return f != null ? f : byPath.get(path + "[]");
    }

    // ---- the path of the operation ----

    private static void pathFindings(DesignFields.Table design, OpenApiModel.Operation op, List<Finding> out) {
        String designPath = design.endpoint();
        if (designPath == null || designPath.equals(op.path())) {
            return;
        }
        String[] d = designPath.split("/", -1);
        String[] c = op.path().split("/", -1);
        if (d.length != c.length) {
            out.add(path(design, designPath, op, "The design calls " + designPath + "; the contract's operation is " + op.label() + "."));
            return;
        }
        for (int i = 0; i < d.length; i++) {
            if (d[i].equals(c[i])) {
                continue;
            }
            boolean bothParams = d[i].startsWith("{") && c[i].startsWith("{");
            out.add(path(design, bothParams ? d[i] : designPath, op, bothParams
                    ? "The design names the path parameter " + d[i] + "; the contract names it " + c[i] + " (" + op.label() + ")."
                    : "The design calls " + designPath + "; the contract's operation is " + op.label() + "."));
        }
    }

    private static Finding path(DesignFields.Table design, String rowKey, OpenApiModel.Operation op, String message) {
        Finding f = new Finding();
        f.kind = Finding.PATH;
        f.design = new Finding.DesignRef(design.chunk(), rowKey, "GET " + design.endpoint());
        f.contract = new Finding.ContractRef(op.pointer(), op.label());
        f.message = message;
        return f;
    }

    // ---- one field present on both sides ----

    private static void compareField(DesignFields.Field field, OpenApiModel.Flat leaf, List<Finding> out) {
        String cType = leaf.valueType();
        String cFormat = leaf.valueFormat();
        String contractText = leaf.path() + ": " + describe(cType, cFormat, leaf.valueEnum()) + ", "
                + (leaf.required() ? "required" : "optional");

        if (field.baseType() != null && cType != null && !typesAgree(field.baseType(), cType)) {
            out.add(of(Finding.TYPE, field, leaf, contractText, "Field " + field.path() + " is " + field.typeText()
                    + " in the design but " + describe(cType, cFormat, List.of()) + " in the contract."));
        }
        boolean formatFinding = false;
        if (field.format() != null && !field.format().equalsIgnoreCase(cFormat == null ? "" : cFormat)
                && (field.baseType() == null || cType == null || typesAgree(field.baseType(), cType))) {
            formatFinding = true;
            out.add(of(Finding.FORMAT, field, leaf, contractText, "Field " + field.path() + " has format " + field.format()
                    + " in the design but " + (cFormat == null ? "no format" : "format " + cFormat) + " in the contract."));
        }
        if (!formatFinding && "number".equals(cType) && "number".equals(field.baseType()) && isMoney(field.path())
                && (cFormat == null || BINARY_FLOAT_FORMATS.contains(cFormat.toLowerCase(Locale.ROOT)))) {
            out.add(of(Finding.FORMAT, field, leaf, contractText, "Field " + field.path() + " is money, but the contract types it as "
                    + describe(cType, cFormat, List.of()) + ", a binary floating-point number that cannot hold decimal "
                    + "amounts exactly. Use a decimal string or an integer of minor units."));
        }
        if (field.mandatory() != leaf.required()) {
            out.add(of(Finding.REQUIRED, field, leaf, contractText, "Field " + field.path() + " is "
                    + (field.mandatory() ? "mandatory in the design but not in the contract's required list"
                            : "optional in the design but required in the contract") + "."));
        }
        enumFinding(field, leaf, contractText, out);
    }

    private static void enumFinding(DesignFields.Field field, OpenApiModel.Flat leaf, String contractText, List<Finding> out) {
        if (field.enumValues().isEmpty()) {
            return;
        }
        List<String> contract = leaf.valueEnum();
        if (contract.isEmpty()) {
            out.add(of(Finding.ENUM, field, leaf, contractText, "Field " + field.path() + " has the values "
                    + String.join(", ", field.enumValues()) + " in the design but the contract lists no enum."));
            return;
        }
        Set<String> onlyDesign = new LinkedHashSet<>(field.enumValues());
        onlyDesign.removeAll(contract);
        Set<String> onlyContract = new LinkedHashSet<>(contract);
        onlyContract.removeAll(field.enumValues());
        if (onlyDesign.isEmpty() && onlyContract.isEmpty()) {
            return;
        }
        StringBuilder msg = new StringBuilder("The values of " + field.path() + " differ.");
        if (!onlyDesign.isEmpty()) {
            msg.append(" Only in the design: ").append(String.join(", ", onlyDesign)).append(".");
        }
        if (!onlyContract.isEmpty()) {
            msg.append(" Only in the contract: ").append(String.join(", ", onlyContract)).append(".");
        }
        out.add(of(Finding.ENUM, field, leaf, contractText, msg.toString()));
    }

    private static Finding of(String kind, DesignFields.Field field, OpenApiModel.Flat leaf, String contractText, String message) {
        Finding f = new Finding();
        f.kind = kind;
        f.design = new Finding.DesignRef(field.chunk(), field.rowKey(), field.text());
        f.contract = new Finding.ContractRef(leaf.pointer(), contractText);
        f.message = message;
        return f;
    }

    private static boolean typesAgree(String design, String contract) {
        return design.equals("enum") ? contract.equals("string") : design.equals(contract);
    }

    private static boolean isMoney(String path) {
        String last = path.substring(path.lastIndexOf('.') + 1);
        for (String w : words(last)) {
            if (MONEY_WORDS.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static String describe(String type, String format, List<String> enums) {
        StringBuilder sb = new StringBuilder(type == null ? "untyped" : type);
        if (format != null) {
            sb.append(" (format ").append(format).append(")");
        }
        if (!enums.isEmpty()) {
            sb.append(" enum [").append(String.join(", ", enums)).append("]");
        }
        return sb.toString();
    }

    // ---- fields on one side only ----

    private static Finding missingInContract(DesignFields.Field field, OpenApiModel.Schema root,
                                             Map<String, OpenApiModel.Flat> byPath, List<OpenApiModel.Flat> unmatchedContract) {
        String parentPath = parent(field.path());
        String pointer = parentPath.isEmpty() ? root.pointer() : pointerOf(byPath, parentPath, root.pointer());
        List<String> candidates = renameCandidates(field.path(), unmatchedContract.stream().map(OpenApiModel.Flat::path).toList());
        Finding f = new Finding();
        f.kind = Finding.MISSING_IN_CONTRACT;
        f.design = new Finding.DesignRef(field.chunk(), field.rowKey(), field.text());
        f.contract = new Finding.ContractRef(pointer, "no property " + field.path().substring(field.path().lastIndexOf('.') + 1)
                + " at this level");
        f.message = "Field " + field.path() + " is in the design but not in the contract's response."
                + (candidates.isEmpty() ? "" : " The contract has " + String.join(", ", candidates)
                        + " at the same place: possibly the same field under another name.");
        return f;
    }

    private static Finding missingInDesign(DesignFields.Table design, OpenApiModel.Flat leaf, List<DesignFields.Field> unmatchedDesign) {
        List<String> candidates = renameCandidates(leaf.path(), unmatchedDesign.stream().map(DesignFields.Field::path).toList());
        Finding f = new Finding();
        f.kind = Finding.MISSING_IN_DESIGN;
        f.design = new Finding.DesignRef(design.chunk(), null, "no row for " + leaf.path());
        f.contract = new Finding.ContractRef(leaf.pointer(), leaf.path() + ": " + describe(leaf.valueType(), leaf.valueFormat(),
                leaf.valueEnum()) + ", " + (leaf.required() ? "required" : "optional"));
        f.message = "Field " + leaf.path() + " is in the contract's response" + (leaf.required() ? " (required)" : "")
                + " but not in the design's final mapping."
                + (candidates.isEmpty() ? "" : " The design has " + String.join(", ", candidates)
                        + " at the same place: possibly the same field under another name.");
        return f;
    }

    private static String pointerOf(Map<String, OpenApiModel.Flat> byPath, String path, String fallback) {
        OpenApiModel.Flat f = find(byPath, path);
        if (f == null) {
            return fallback;
        }
        OpenApiModel.Schema s = f.schema();
        while (s.items() != null) {
            s = s.items();
        }
        return s.pointer();
    }

    private static String parent(String path) {
        int i = path.lastIndexOf('.');
        return i < 0 ? "" : path.substring(0, i);
    }

    /** Names on the other side, at the same level, that share a word with this one ({@code orderId}, {@code orderNumber}). */
    private static List<String> renameCandidates(String path, List<String> others) {
        String parent = parent(path);
        Set<String> mine = words(path.substring(path.lastIndexOf('.') + 1));
        List<String> out = new ArrayList<>();
        for (String o : others) {
            if (!parent(o).equals(parent) || o.equals(path)) {
                continue;
            }
            Set<String> theirs = words(o.substring(o.lastIndexOf('.') + 1));
            theirs.retainAll(mine);
            if (!theirs.isEmpty()) {
                out.add(o);
            }
        }
        return out;
    }

    private static Set<String> words(String name) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = WORDS.matcher(name.replace("[]", ""));
        while (m.find()) {
            out.add(m.group().toLowerCase(Locale.ROOT));
        }
        out.removeAll(GENERIC_WORDS);
        return out;
    }
}

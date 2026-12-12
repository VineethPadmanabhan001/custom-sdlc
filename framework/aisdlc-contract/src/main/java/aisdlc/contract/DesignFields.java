package aisdlc.contract;

import aisdlc.ingest.DesignModel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The fields of the design's final API mapping table (header starts with {@code API field}): path, type, mandatory,
 * source and rule, with the type text read into a base type and a format, and the enum values the design lists.
 */
final class DesignFields {

    /** One row of the final table. {@code baseType} is null when the type text is not understood. */
    record Field(String chunk, String rowKey, String path, String typeText, String baseType, String format,
                 boolean mandatory, String source, String rule, List<String> enumValues, String text) {
    }

    /** The table and where it is. */
    record Table(String chunk, List<Field> fields, String endpoint) {
    }

    private static final Set<String> FORMATS = Set.of("date", "date-time", "time", "uuid", "email", "uri", "url", "int32",
            "int64", "float", "double", "byte", "binary", "password", "hostname", "ipv4", "ipv6", "duration");
    private static final Pattern TYPE = Pattern.compile("^\\s*([A-Za-z][A-Za-z -]*?)\\s*(?:\\((.*)\\))?\\s*$");
    private static final Pattern TABLE_REF = Pattern.compile("(?i)\\btable\\s+(\\d+(?:\\.\\d+)*)");
    private static final Pattern CONSTANT = Pattern.compile("\\b[A-Z][A-Z0-9_]+\\b");
    private static final Pattern ENDPOINT = Pattern.compile("(?i)\\bGET\\s+(/[^\\s`,;]+)");

    private DesignFields() {
    }

    static Optional<Table> read(DesignModel design) {
        Optional<DesignModel.TableRef> ref = design.findTableByFirstHeader("API field");
        if (ref.isEmpty()) {
            return Optional.empty();
        }
        DesignModel.Table t = ref.get().table();
        String chunk = ref.get().chunk().id();
        int cType = column(t, "Type", 1);
        int cMandatory = column(t, "Mandatory", 2);
        int cSource = column(t, "Source", 3);
        int cRule = column(t, "Rule", 4);
        List<Field> fields = new ArrayList<>();
        for (DesignModel.Row row : t.rows()) {
            String path = row.cell(0).replace("`", "").replaceFirst("^\\$\\.", "").replaceAll("\\s+", "");
            if (path.isEmpty()) {
                continue;
            }
            String typeText = row.cell(cType).strip();
            String rule = row.cell(cRule).strip();
            String source = row.cell(cSource).strip();
            String[] parsed = parseType(typeText);
            List<String> values = enumValues(parsed[0], typeText, rule, source, design);
            fields.add(new Field(chunk, row.key(), path, typeText, parsed[0], parsed[1], isMandatory(row.cell(cMandatory)),
                    source, rule, values, "API field " + row.cell(0) + ": " + typeText + ", mandatory " + row.cell(cMandatory).strip()
                            + (rule.isEmpty() ? "" : ", rule: " + rule)));
        }
        String endpoint = null;
        Matcher m = ENDPOINT.matcher(ref.get().chunk().text());
        if (m.find()) {
            endpoint = m.group(1).replaceAll("[.,)]+$", "");
        }
        return Optional.of(new Table(chunk, List.copyOf(fields), endpoint));
    }

    private static int column(DesignModel.Table t, String name, int fallback) {
        int c = t.column(name);
        return c >= 0 ? c : fallback;
    }

    static boolean isMandatory(String text) {
        String s = text.strip().toLowerCase(Locale.ROOT);
        return s.equals("yes") || s.equals("y") || s.equals("true") || s.equals("mandatory") || s.equals("required")
                || s.equals("m") || s.equals("x");
    }

    /** Reads {@code string (date-time)} into {base type, format}; both null when the type is not understood. */
    static String[] parseType(String text) {
        Matcher m = TYPE.matcher(text);
        if (!m.matches()) {
            return new String[] {null, null};
        }
        String base = m.group(1).strip().toLowerCase(Locale.ROOT);
        String paren = m.group(2) == null ? "" : m.group(2).strip().toLowerCase(Locale.ROOT);
        String format = FORMATS.contains(paren) ? paren : null;
        switch (base) {
            case "string", "text", "varchar", "char":
                return new String[] {"string", format};
            case "number", "decimal", "numeric", "float", "double", "money":
                return new String[] {"number", format != null ? format : base.equals("float") || base.equals("double") ? base : null};
            case "integer", "int", "long", "short", "bigint":
                return new String[] {"integer", format};
            case "boolean", "bool":
                return new String[] {"boolean", null};
            case "enum":
                return new String[] {"enum", null};
            case "object":
                return new String[] {"object", null};
            case "array", "list":
                return new String[] {"array", null};
            case "date":
                return new String[] {"string", "date"};
            case "datetime", "date-time", "timestamp", "date time":
                return new String[] {"string", "date-time"};
            default:
                return new String[] {null, null};
        }
    }

    /** The enum values the design gives for a field, from its type text, its rule, a referenced table or its source row. */
    private static List<String> enumValues(String baseType, String typeText, String rule, String source, DesignModel design) {
        if (!"enum".equals(baseType)) {
            return List.of();
        }
        Set<String> values = new LinkedHashSet<>();
        Matcher paren = Pattern.compile("\\((.*)\\)").matcher(typeText);
        if (paren.find()) {
            constants(paren.group(1), values);
        }
        if (values.size() < 2) {
            values.clear();
            Matcher ref = TABLE_REF.matcher(rule);
            if (ref.find()) {
                design.chunkByNumber(ref.group(1)).ifPresent(chunk -> {
                    if (!chunk.tables().isEmpty()) {
                        DesignModel.Table t = chunk.tables().get(0);
                        int last = t.header().size() - 1;
                        for (DesignModel.Row row : t.rows()) {
                            String v = row.cell(last).strip();
                            if (v.matches("[A-Za-z0-9_.-]+")) {
                                values.add(v);
                            }
                        }
                    }
                });
            }
        }
        if (values.size() < 2) {
            values.clear();
            constants(rule, values);
        }
        if (values.size() < 2) {
            values.clear();
            String[] words = source.strip().split("\\s+");
            String name = words.length == 0 ? "" : words[words.length - 1];
            if (!name.isEmpty()) {
                for (DesignModel.TableRef t : design.tables()) {
                    t.table().row(name).ifPresent(row -> constants(String.join(" ", row.cells().subList(1, row.cells().size())), values));
                    if (values.size() >= 2) {
                        break;
                    }
                }
            }
        }
        return values.size() >= 2 ? List.copyOf(values) : List.of();
    }

    private static void constants(String text, Set<String> out) {
        Matcher m = CONSTANT.matcher(text);
        while (m.find()) {
            out.add(m.group());
        }
    }
}

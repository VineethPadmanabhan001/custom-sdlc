package aisdlc.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JSON and YAML helpers. Output is pretty-printed with two-space indent and LF line endings, keys in the order of the
 * object (use {@code @JsonPropertyOrder} or a {@code LinkedHashMap}), and never sorted. Files end with one LF.
 */
public final class Json {

    private static final ObjectMapper JSON = configure(new ObjectMapper());
    private static final ObjectMapper YAML = configure(new ObjectMapper(
            new YAMLFactory()
                    .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                    .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
                    .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
                    .enable(YAMLGenerator.Feature.INDENT_ARRAYS_WITH_INDICATOR)));
    private static final ObjectWriter PRETTY = JSON.writer(printer());

    private Json() {
    }

    private static ObjectMapper configure(ObjectMapper m) {
        m.registerModule(new JavaTimeModule());
        m.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        m.configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
        m.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false);
        return m;
    }

    private static DefaultPrettyPrinter printer() {
        DefaultIndenter indenter = new DefaultIndenter("  ", "\n");
        Separators seps = Separators.createDefaultInstance()
                .withObjectFieldValueSpacing(Separators.Spacing.AFTER)
                .withObjectEmptySeparator("")
                .withArrayEmptySeparator("");
        return new DefaultPrettyPrinter()
                .withSeparators(seps)
                .withObjectIndenter(indenter)
                .withArrayIndenter(indenter);
    }

    /** The shared JSON mapper (do not change its configuration). */
    public static ObjectMapper mapper() {
        return JSON;
    }

    /** The shared YAML mapper (do not change its configuration). */
    public static ObjectMapper yamlMapper() {
        return YAML;
    }

    /** Pretty JSON, LF line endings, no trailing newline. */
    public static String pretty(Object value) {
        try {
            return PRETTY.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw AisdlcException.internal("cannot write JSON: " + e.getOriginalMessage(), e);
        }
    }

    /** Compact JSON on one line. */
    public static String compact(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw AisdlcException.internal("cannot write JSON: " + e.getOriginalMessage(), e);
        }
    }

    public static String toYaml(Object value) {
        try {
            return YAML.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw AisdlcException.internal("cannot write YAML: " + e.getOriginalMessage(), e);
        }
    }

    public static JsonNode parse(String json) {
        try {
            return JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw AisdlcException.usage("not valid JSON: " + e.getOriginalMessage());
        }
    }

    public static JsonNode parseYaml(String yaml) {
        try {
            return YAML.readTree(yaml);
        } catch (JsonProcessingException e) {
            throw AisdlcException.usage("not valid YAML: " + e.getOriginalMessage());
        }
    }

    public static <T> T parse(String json, Class<T> type) {
        try {
            return JSON.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw AisdlcException.usage("not valid JSON: " + e.getOriginalMessage());
        }
    }

    /** Reads a JSON file into a type. */
    public static <T> T read(Path file, Class<T> type) {
        try {
            return JSON.readValue(TextFiles.read(file), type);
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + file + " as JSON: " + messageOf(e));
        }
    }

    public static JsonNode readTree(Path file) {
        return parse(TextFiles.read(file));
    }

    public static JsonNode readYamlTree(Path file) {
        try {
            return YAML.readTree(TextFiles.read(file));
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + file + " as YAML: " + messageOf(e));
        }
    }

    /** Reads a YAML file as a map in file order; an empty file gives an empty map. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> readYamlMap(Path file) {
        try {
            String text = TextFiles.read(file);
            if (text.isBlank()) {
                return new LinkedHashMap<>();
            }
            JsonNode node = YAML.readTree(text);
            if (node == null || node.isMissingNode() || node.isNull()) {
                return new LinkedHashMap<>();
            }
            if (!node.isObject()) {
                throw AisdlcException.usage(file + " must hold a map at the top level");
            }
            return YAML.convertValue(node, LinkedHashMap.class);
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + file + " as YAML: " + messageOf(e));
        }
    }

    /** Writes pretty JSON plus one LF, atomically, creating parent folders. */
    public static void write(Path file, Object value) {
        TextFiles.writeAtomic(file, pretty(value) + "\n");
    }

    /** Writes YAML, atomically. */
    public static void writeYaml(Path file, Object value) {
        TextFiles.writeAtomic(file, toYaml(value));
    }

    private static String messageOf(IOException e) {
        if (e instanceof JsonProcessingException j) {
            return j.getOriginalMessage();
        }
        return e.getMessage();
    }
}

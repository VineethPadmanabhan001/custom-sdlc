package aisdlc.knowledge;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * One microskill, read from its {@code SKILL.md} (design section 14.4.2). Text values the file leaves out are null
 * (lists empty), so a skill with problems still reads.
 *
 * @param id             {@code metadata.aisdlc-id}, {@code <domain>.<topic>}
 * @param name           the front matter {@code name}: the ID with a hyphen for the dot
 * @param description    the front matter {@code description}, one line
 * @param kind           {@code aisdlc-kind}: {@code integration} or {@code practice}
 * @param aliases        {@code aisdlc-aliases}
 * @param artifacts      {@code aisdlc-artifacts}
 * @param requires       {@code aisdlc-requires}: the IDs this skill rests on
 * @param whenOperations {@code aisdlc-when-operations: any}
 * @param whenFiles      {@code aisdlc-when-files}: globs
 * @param whenCode       {@code aisdlc-when-code}: tokens
 * @param owner          {@code aisdlc-owner}: a team or a role; null when not named
 * @param sample         {@code aisdlc-sample: true}
 * @param sections       the fixed sections by key ({@link SectionCutter#KEYS}), each without its heading
 * @param must           the numbered rules under {@code ## Must}
 * @param checks         the check lines under {@code ## Check}
 * @param references     the other files of the skill's folder, relative to it, with {@code /}
 * @param folder         the skill's folder
 * @param skillMd        its {@code SKILL.md}
 * @param sha256         the SHA-256 of {@code SKILL.md} (its text with LF line ends, so a checkout's line ends do not
 *                       change it); null when the file cannot be read
 */
public record Microskill(String id, String name, String description, String kind, List<String> aliases,
                         List<Artifact> artifacts, List<String> requires, boolean whenOperations, List<String> whenFiles,
                         List<String> whenCode, String owner, boolean sample, Map<String, String> sections, List<Rule> must,
                         List<Check> checks, List<String> references, Path folder, Path skillMd, String sha256) {

    /** {@code aisdlc-kind: integration}: one system. */
    public static final String KIND_INTEGRATION = "integration";
    /** {@code aisdlc-kind: practice}: one engineering concern, across systems. */
    public static final String KIND_PRACTICE = "practice";

    /**
     * An {@code aisdlc-artifacts} entry: {@code group:artifact}, with the major version the skill was written for when
     * it names one ({@code com.acme:carrier-client:2}).
     */
    public record Artifact(String group, String artifact, Integer major) {

        /** {@code group:artifact}, or {@code group:artifact:major}. */
        @Override
        public String toString() {
            return group + ":" + artifact + (major == null ? "" : ":" + major);
        }

        /** {@code group:artifact}. */
        public String key() {
            return group + ":" + artifact;
        }
    }

    /** A {@code Must} rule: {@code M1.} and its text. */
    public record Rule(String id, String text) { }

    /** A check line: the rule it confirms ({@code M1}) and its text. */
    public record Check(String rule, String text) { }

    public Microskill {
        aliases = List.copyOf(aliases);
        artifacts = List.copyOf(artifacts);
        requires = List.copyOf(requires);
        whenFiles = List.copyOf(whenFiles);
        whenCode = List.copyOf(whenCode);
        sections = Map.copyOf(sections);
        must = List.copyOf(must);
        checks = List.copyOf(checks);
        references = List.copyOf(references);
    }

    /** The section's text without its heading; empty when the skill has none. */
    public String section(String key) {
        return sections.getOrDefault(key, "");
    }

    /** The folder's name, which must be the ID with a hyphen for the dot. */
    public String folderName() {
        return folder == null || folder.getFileName() == null ? null : folder.getFileName().toString();
    }
}

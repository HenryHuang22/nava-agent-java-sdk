package io.nova.agent.pack;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Splits a {@code SKILL.md} into YAML frontmatter (between two {@code ---} lines at the top)
 * and body. Delegates YAML parsing to Jackson. Does NOT enforce required fields — that is the
 * job of {@link SkillPackValidator}. Structural failures (missing frontmatter fences, malformed
 * YAML) surface as {@link SkillManifestException}.
 */
public class SkillManifestParser {

    private static final String FENCE = "---";
    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    public SkillPack parse(String content, Map<String, String> references, Path source) {
        if (content == null) throw new SkillManifestException("SKILL.md content is null (source=" + source + ")");
        String normalized = content.replace("\r\n", "\n");
        if (!normalized.startsWith(FENCE + "\n") && !normalized.startsWith(FENCE + "\r\n")) {
            throw new SkillManifestException("SKILL.md missing YAML frontmatter fence '---' at start (source=" + source + ")");
        }
        int fenceEnd = normalized.indexOf("\n" + FENCE, FENCE.length());
        if (fenceEnd < 0) {
            throw new SkillManifestException("SKILL.md missing closing '---' after frontmatter (source=" + source + ")");
        }
        String yamlBlock = normalized.substring(FENCE.length() + 1, fenceEnd);
        int bodyStart = fenceEnd + ("\n" + FENCE).length();
        // Skip the newline after the closing fence
        if (bodyStart < normalized.length() && normalized.charAt(bodyStart) == '\n') bodyStart++;
        String body = bodyStart < normalized.length() ? normalized.substring(bodyStart) : "";

        Map<String, Object> tree;
        try {
            tree = yaml.readValue(yamlBlock, Map.class);
        } catch (Exception e) {
            throw new SkillManifestException("Failed to parse SKILL.md frontmatter YAML (source=" + source + "): " + e.getMessage(), e);
        }
        if (tree == null) tree = Map.of();

        SkillManifest manifest = new SkillManifest(
                str(tree.get("name")),
                str(tree.get("description")),
                str(tree.get("when-to-use")),
                stringList(tree.get("uses")),
                stringList(tree.get("examples"))
        );
        return new SkillPack(manifest, body, references == null ? Map.of() : Map.copyOf(references), source);
    }

    private static String str(Object v) { return v == null ? null : v.toString(); }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Object v) {
        if (v == null) return List.of();
        if (v instanceof List<?> list) return list.stream().map(String::valueOf).toList();
        throw new SkillManifestException("expected a list, got: " + v.getClass().getSimpleName());
    }
}

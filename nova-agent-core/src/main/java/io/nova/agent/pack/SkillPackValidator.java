package io.nova.agent.pack;

import io.nova.agent.skill.SkillRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Load-time static validation for {@link SkillPack}s. Enforces required frontmatter fields and
 * that every entry in {@code uses} corresponds to a currently-registered atomic skill.
 * Runtime enforcement (denying tool calls outside {@code uses}) is out of scope — the field
 * is documentation + load-time safety net only.
 */
public class SkillPackValidator {

    public void validate(SkillPack pack, SkillRegistry atomicRegistry) {
        validateStructure(pack);
        validateUses(pack, atomicRegistry);
    }

    /**
     * Structural checks that don't need the atomic registry: required frontmatter fields.
     * Safe to run early in context refresh, before skill beans have been post-processed.
     */
    public void validateStructure(SkillPack pack) {
        if (pack == null) throw new SkillManifestException("pack is null");
        SkillManifest m = pack.manifest();
        String source = pack.source() == null ? "?" : pack.source().toString();

        List<String> issues = new ArrayList<>();
        if (isBlank(m.name()))        issues.add("'name' is required");
        if (isBlank(m.description())) issues.add("'description' is required");
        if (isBlank(m.whenToUse()))   issues.add("'when-to-use' is required");

        if (!issues.isEmpty()) {
            throw new SkillManifestException("Skill pack '" + m.name() + "' (source=" + source + ") is invalid: "
                    + String.join("; ", issues));
        }
    }

    /**
     * Checks that every entry in {@code uses} is a registered atomic skill. Requires the
     * {@link SkillRegistry} to be fully populated, so this must run AFTER all skill beans are
     * post-processed — not during {@code novaSkillPackRegistry} construction.
     */
    public void validateUses(SkillPack pack, SkillRegistry atomicRegistry) {
        if (pack == null) throw new SkillManifestException("pack is null");
        SkillManifest m = pack.manifest();
        if (m.uses() == null || m.uses().isEmpty()) return;
        String source = pack.source() == null ? "?" : pack.source().toString();

        List<String> issues = new ArrayList<>();
        for (String use : m.uses()) {
            if (atomicRegistry.find(use).isEmpty()) {
                issues.add("'uses' entry '" + use + "' is not a registered atomic skill");
            }
        }
        if (!issues.isEmpty()) {
            throw new SkillManifestException("Skill pack '" + m.name() + "' (source=" + source + ") is invalid: "
                    + String.join("; ", issues));
        }
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
}

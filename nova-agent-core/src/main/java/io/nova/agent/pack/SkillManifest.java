package io.nova.agent.pack;

import java.util.List;

/** Frontmatter of a SKILL.md, as parsed. Fields may be blank/empty — validation is separate. */
public record SkillManifest(
        String name,
        String description,
        String whenToUse,
        List<String> uses,
        List<String> examples
) {}

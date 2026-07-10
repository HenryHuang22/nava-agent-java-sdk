package io.nova.agent.authoring;

import io.nova.agent.pack.SkillManifest;

public record Draft(SkillManifest frontmatter, String body) {}

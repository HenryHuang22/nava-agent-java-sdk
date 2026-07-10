package io.nova.agent.pack;

import java.net.URI;
import java.util.Map;

/**
 * A loaded skill pack: parsed manifest + raw body markdown + optional {@code references/} files
 * (map from relative filename → content). {@code source} is where the loader picked it up
 * (classpath resource URL or filesystem URI), used for override warnings and diagnostics.
 *
 * <p>Source is a {@link URI} — not {@link java.nio.file.Path} — because classpath-loaded packs
 * come from URLs like {@code jar:file:/opt/app.jar!/META-INF/skills/foo/SKILL.md} that
 * {@code Path.of} rejects on Windows (the extra colon breaks its parser).
 */
public record SkillPack(
        SkillManifest manifest,
        String body,
        Map<String, String> references,
        URI source
) {}

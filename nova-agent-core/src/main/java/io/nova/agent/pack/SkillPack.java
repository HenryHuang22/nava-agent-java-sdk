package io.nova.agent.pack;

import java.nio.file.Path;
import java.util.Map;

/**
 * A loaded skill pack: parsed manifest + raw body markdown + optional {@code references/} files
 * (map from relative filename → content). {@code source} is where the loader picked it up
 * (classpath resource url path or filesystem path), used for override warnings and diagnostics.
 */
public record SkillPack(
        SkillManifest manifest,
        String body,
        Map<String, String> references,
        Path source
) {}

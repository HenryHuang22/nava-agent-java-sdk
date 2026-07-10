package io.nova.agent.authoring;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public class DefaultFileSystemStorage implements SkillPackStorage {
    private final Path root;

    public DefaultFileSystemStorage(Path root) { this.root = root; }

    @Override
    public Path write(String name, String skillMdContent) throws IOException {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        Path file = dir.resolve("SKILL.md");
        Files.writeString(file, skillMdContent, StandardCharsets.UTF_8);
        return file;
    }

    @Override
    public boolean exists(String name) { return Files.isRegularFile(root.resolve(name).resolve("SKILL.md")); }
}

package io.nova.agent.authoring;

import java.io.IOException;
import java.nio.file.Path;

public interface SkillPackStorage {
    Path write(String name, String skillMdContent) throws IOException;
    boolean exists(String name);
}

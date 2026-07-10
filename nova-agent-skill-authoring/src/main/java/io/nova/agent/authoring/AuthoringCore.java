package io.nova.agent.authoring;

import java.io.IOException;
import java.nio.file.Path;

public interface AuthoringCore {
    Draft draft(String userIntent, DraftOptions opts);
    Draft revise(Draft current, String feedback);
    ValidationReport validate(Draft draft);
    Path save(Draft draft, SkillPackStorage storage, SaveOptions opts) throws IOException;
}

package io.nova.agent.spring.pack;

import io.nova.agent.annotation.ErrorPolicy;
import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.schema.JsonSchema;
import io.nova.agent.session.Session;
import io.nova.agent.skill.SkillDescriptor;

import java.util.List;
import java.util.Map;

/**
 * The system-level {@code load_skill(name)} tool. Its {@link SkillDescriptor} is exposed to the
 * LLM alongside atomic-skill tools, but the executor short-circuits calls to
 * {@link #NAME} and dispatches them to {@link #invoke(String, Session)} instead of the reflective
 * invoker. The tool mutates {@link Session#activateSkill(String)} and returns the tool response
 * text the LLM will see.
 */
public class LoadSkillTool {

    public static final String NAME = "load_skill";

    private final SkillPackRegistry packs;
    private final SkillDescriptor descriptor;

    public LoadSkillTool(SkillPackRegistry packs) {
        this.packs = packs;
        JsonSchema schema = JsonSchema.object()
                .properties(Map.of("name", JsonSchema.of("string").build()))
                .required(List.of("name"))
                .build();
        this.descriptor = new SkillDescriptor(
                NAME,
                "Load the operation manual for a named skill pack. Call before performing a task"
                        + " that matches a skill's when-to-use hint. The manual will be injected"
                        + " into your context for the rest of the session.",
                List.of(),
                ErrorPolicy.RETURN_TO_MODEL,
                0L,
                schema,
                JsonSchema.of("string").build(),
                List.of(),
                null   // invoker: executor short-circuits this by name
        );
    }

    public SkillDescriptor descriptor() { return descriptor; }

    public String invoke(String name, Session session) {
        if (name == null || name.isBlank()) return "load_skill: 'name' argument is required";
        if (packs.find(name).isEmpty()) {
            return "skill '" + name + "' not found; only names listed under Available Skills are loadable";
        }
        boolean added = session.activateSkill(name);
        if (!added) return "skill '" + name + "' is already active in this session";
        return "skill '" + name + "' activated; follow its instructions in subsequent turns";
    }
}

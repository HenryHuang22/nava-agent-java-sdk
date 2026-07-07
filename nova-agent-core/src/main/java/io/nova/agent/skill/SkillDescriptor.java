package io.nova.agent.skill;

import io.nova.agent.annotation.ErrorPolicy;
import io.nova.agent.schema.JsonSchema;

import java.util.List;

public record SkillDescriptor(
        String name,
        String description,
        List<String> tags,
        ErrorPolicy onError,
        long timeoutMs,
        JsonSchema inputSchema,
        JsonSchema outputSchema,
        List<ExamplePair> examples,
        SkillInvoker invoker
) {}

package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.*;
import io.nova.agent.schema.JsonSchema;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.schema.UnsupportedTypeException;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;

public final class SkillRegistrar {
    private SkillRegistrar() {}

    public static List<SkillDescriptor> build(Object bean, Class<?> clazz,
                                              JsonSchemaGenerator gen, ObjectMapper mapper) {
        AgentSkillGroup group = clazz.getAnnotation(AgentSkillGroup.class);
        if (group != null && !group.enabled()) return List.of();
        String groupPrefix = (group != null && !group.description().isBlank()) ? group.description() + ". " : "";

        List<SkillDescriptor> out = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            AgentSkill s = m.getAnnotation(AgentSkill.class);
            if (s == null) continue;

            String desc = s.description();
            if (desc == null || desc.isBlank())
                throw new SkillRegistrationException("@" + AgentSkill.class.getSimpleName()
                        + " on " + clazz.getName() + "#" + m.getName() + " has blank description");
            if (m.getParameters().length == 0 && m.getReturnType() == void.class)
                throw new SkillRegistrationException("Skill " + m.getName() + " has no params and returns void — nothing for the agent to do");

            List<String> names;
            try {
                names = ParameterNameResolver.resolve(m);
            } catch (IllegalStateException e) {
                throw new SkillRegistrationException(e.getMessage());
            }

            Map<String, JsonSchema> props = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();
            Parameter[] params = m.getParameters();
            for (int i = 0; i < params.length; i++) {
                try {
                    props.put(names.get(i), gen.generate(params[i].getParameterizedType()));
                } catch (UnsupportedTypeException ute) {
                    throw new SkillRegistrationException("Parameter '" + names.get(i) + "' of "
                            + clazz.getName() + "#" + m.getName() + ": " + ute.getMessage());
                }
                Param meta = params[i].getAnnotation(Param.class);
                boolean optional = meta != null && !meta.required();
                if (!optional) required.add(names.get(i));
            }

            JsonSchema input = JsonSchema.object().properties(props).required(required).build();

            JsonSchema output;
            try {
                output = gen.generate(m.getGenericReturnType());
            } catch (UnsupportedTypeException ute) {
                throw new SkillRegistrationException("Return type of " + clazz.getName()
                        + "#" + m.getName() + ": " + ute.getMessage());
            }

            List<ExamplePair> examples = new ArrayList<>();
            Example[] exs = m.getAnnotationsByType(Example.class);
            for (Example e : exs) examples.add(new ExamplePair(e.input(), e.output(), e.note()));

            String name = !s.name().isBlank() ? s.name() : snake(m.getName());
            String fullDesc = groupPrefix + desc + examplesSuffix(s.examples(), exs);
            long timeout = s.timeoutMs() > 0 ? s.timeoutMs() : 0L;

            out.add(new SkillDescriptor(
                    name, fullDesc, Arrays.asList(s.tags()), s.onError(), timeout,
                    input, output, examples,
                    SkillInvoker.forBean(bean, m, mapper, names)
            ));
        }
        return out;
    }

    private static String examplesSuffix(String[] inline, Example[] annotated) {
        StringBuilder sb = new StringBuilder();
        for (String e : inline) sb.append("\nExample: ").append(e);
        for (Example e : annotated) sb.append("\nExample input: ").append(e.input())
                .append(" -> output: ").append(e.output());
        return sb.toString();
    }

    static String snake(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase();
    }
}

package io.nova.agent.skill;

import io.nova.agent.annotation.Param;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;

public final class ParameterNameResolver {
    private ParameterNameResolver() {}

    public static List<String> resolve(Method method) {
        Parameter[] params = method.getParameters();
        List<String> names = new ArrayList<>(params.length);
        for (Parameter p : params) {
            Param meta = p.getAnnotation(Param.class);
            String name = (meta != null && !meta.name().isEmpty()) ? meta.name() : p.getName();
            if (name == null || name.isBlank() || name.startsWith("arg") || name.equals("arg0")) {
                throw new IllegalStateException(
                        "Cannot resolve parameter name on " + method.getDeclaringClass().getSimpleName()
                                + "." + method.getName() + ". Enable -parameters or use @Param(name=...).");
            }
            names.add(name);
        }
        return names;
    }
}

package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

public interface SkillInvoker {
    Object invoke(Map<String, Object> args);
    Method method();
    Object target();

    static SkillInvoker forBean(Object bean, Method method, ObjectMapper mapper, List<String> resolvedNames) {
        return new ReflectiveSkillInvoker(bean, method, mapper, resolvedNames);
    }
}

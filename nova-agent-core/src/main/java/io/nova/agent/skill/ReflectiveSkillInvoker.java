package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

class ReflectiveSkillInvoker implements SkillInvoker {
    private final Object bean;
    private final Method method;
    private final ObjectMapper mapper;
    private final List<String> paramNames;

    ReflectiveSkillInvoker(Object bean, Method method, ObjectMapper mapper, List<String> resolvedNames) {
        this.bean = bean;
        this.method = method;
        this.mapper = mapper;
        this.paramNames = resolvedNames;
    }

    @Override
    public Object invoke(Map<String, Object> args) {
        Parameter[] params = method.getParameters();
        Object[] bound = new Object[params.length];
        for (int i = 0; i < params.length; i++) {
            String name = paramNames.get(i);
            if (!args.containsKey(name)) {
                throw new IllegalArgumentException("Missing argument '" + name + "' for skill " + method.getName());
            }
            bound[i] = convert(args.get(name), params[i].getParameterizedType());
        }
        try {
            return method.invoke(bean, bound);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) throw re;
            throw new RuntimeException(cause);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Object convert(Object value, Type targetType) {
        return mapper.convertValue(value, mapper.constructType(targetType));
    }

    @Override public Method method() { return method; }
    @Override public Object target() { return bean; }
}

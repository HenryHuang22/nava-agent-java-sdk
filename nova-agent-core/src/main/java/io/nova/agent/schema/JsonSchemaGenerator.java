package io.nova.agent.schema;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.reflect.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.*;
import java.util.*;

public class JsonSchemaGenerator {

    private final ObjectMapper mapper;

    public JsonSchemaGenerator(ObjectMapper mapper) { this.mapper = mapper; }

    public JsonSchema generate(Type type) {
        if (type instanceof Class<?> c) return generateClass(c);
        if (type instanceof ParameterizedType pt) return generateParameterized(pt);
        throw new UnsupportedTypeException("Unsupported type: " + type);
    }

    private JsonSchema generateClass(Class<?> c) {
        if (c == String.class || c == char.class || c == Character.class)
            return JsonSchema.of("string").build();
        if (c == int.class || c == long.class || c == short.class || c == byte.class
                || c == Integer.class || c == Long.class || c == Short.class || c == Byte.class
                || c == BigInteger.class)
            return JsonSchema.of("integer").build();
        if (c == float.class || c == double.class || c == Float.class || c == Double.class
                || c == BigDecimal.class)
            return JsonSchema.of("number").build();
        if (c == boolean.class || c == Boolean.class)
            return JsonSchema.of("boolean").build();
        if (c == LocalDate.class)
            return JsonSchema.of("string").format("date").build();
        if (c == Instant.class || c == LocalDateTime.class || c == OffsetDateTime.class
                || c == ZonedDateTime.class)
            return JsonSchema.of("string").format("date-time").build();
        if (c.isEnum())
            return JsonSchema.of("string").enumValues(Arrays.stream(c.getEnumConstants())
                    .map(Object::toString).toList()).build();
        if (c == Object.class)
            throw new UnsupportedTypeException("java.lang.Object is not supported (too vague for the LLM)");
        if (c == void.class || c == Void.class)
            return JsonSchema.object().description("void; returns {\"ok\":true}").build();
        if (c.isArray())
            return JsonSchema.of("array").items(generateClass(c.getComponentType())).build();
        if (Map.class.isAssignableFrom(c))
            throw new UnsupportedTypeException("Raw Map without generic parameters is not supported: " + c.getName());
        if (List.class.isAssignableFrom(c) || Set.class.isAssignableFrom(c))
            throw new UnsupportedTypeException("Raw collection without generic parameters is not supported: " + c.getName());
        if (c.isRecord() || isPojo(c))
            return generateRecordOrPojo(c);
        // Fallback: anything we can't describe (e.g. Thread, InputStream)
        if (c.getName().startsWith("java.")) {
            throw new UnsupportedTypeException("Unsupported JDK type: " + c.getName());
        }
        return generateRecordOrPojo(c);
    }

    private boolean isPojo(Class<?> c) {
        if (c.isInterface() || c.isEnum() || c.isPrimitive() || c.isRecord()) return false;
        if (c.getName().startsWith("java.")) return false;
        return !Modifier.isAbstract(c.getModifiers());
    }

    private JsonSchema generateRecordOrPojo(Class<?> c) {
        Map<String, JsonSchema> props = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        RecordComponent[] comps = c.getRecordComponents();
        if (comps != null && comps.length > 0) {
            for (RecordComponent rc : comps) {
                addProperty(props, required, rc.getName(), rc.getGenericType(), rc.getAnnotations());
            }
        } else {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || Modifier.isTransient(f.getModifiers())) continue;
                addProperty(props, required, f.getName(), f.getGenericType(), f.getAnnotations());
            }
        }
        return JsonSchema.object().properties(props).required(required).description(c.getSimpleName()).build();
    }

    private void addProperty(Map<String, JsonSchema> props, List<String> required,
                             String name, Type type, java.lang.annotation.Annotation[] annotated) {
        boolean optional = false;
        Type resolved = type;
        if (type instanceof ParameterizedType pt && pt.getRawType() == Optional.class) {
            optional = true;
            resolved = pt.getActualTypeArguments()[0];
        }
        props.put(name, generate(resolved));
        if (!optional) required.add(name);
    }

    private JsonSchema generateParameterized(ParameterizedType pt) {
        Class<?> raw = (Class<?>) pt.getRawType();
        Type[] args = pt.getActualTypeArguments();
        if (Optional.class == raw) return generate(args[0]);
        if (List.class.isAssignableFrom(raw) || Set.class.isAssignableFrom(raw)) {
            return JsonSchema.of("array").items(generate(args[0])).build();
        }
        if (Map.class.isAssignableFrom(raw)) {
            return JsonSchema.object().additionalProperties(generate(args[1])).build();
        }
        // Parameterized POJO: regenerate with resolved args
        Map<String, JsonSchema> props = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        TypeVariable<?>[] params = raw.getTypeParameters();
        java.util.Map<String, Type> binding = new HashMap<>();
        for (int i = 0; i < params.length && i < args.length; i++) binding.put(params[i].getName(), args[i]);
        for (RecordComponent rc : raw.getRecordComponents()) {
            addProperty(props, required, rc.getName(), resolve(rc.getGenericType(), binding), rc.getAnnotations());
        }
        return JsonSchema.object().properties(props).required(required).description(raw.getSimpleName()).build();
    }

    private Type resolve(Type t, Map<String, Type> binding) {
        if (t instanceof TypeVariable<?> tv && binding.containsKey(tv.getName())) return binding.get(tv.getName());
        return t;
    }

    ObjectMapper objectMapper() { return mapper; }
}

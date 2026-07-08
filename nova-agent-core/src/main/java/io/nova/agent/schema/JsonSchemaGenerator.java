package io.nova.agent.schema;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Generates a JSON Schema for a Java {@link Type} for use by the LLM tool-calling protocol.
 *
 * <p>Design:
 * <ul>
 *   <li>Every path goes through {@link #generate(Type, GenerationContext)} → the type is
 *       first {@linkplain GenerationContext#resolve(Type) resolved} against the current
 *       type-variable binding, so downstream code only sees {@link Class},
 *       {@link ParameterizedType}, or {@link GenericArrayType}.</li>
 *   <li>Records and POJOs share a single structured-type path
 *       ({@link #generateStructured(Class, Type[], GenerationContext)}), so a bug fixed in
 *       one is fixed in both.</li>
 *   <li>Self-referencing types (e.g. {@code class Node { Node next; }}) are rejected with
 *       a clear error, not a stack overflow.</li>
 * </ul>
 */
public class JsonSchemaGenerator {

    private final ObjectMapper mapper;

    public JsonSchemaGenerator(ObjectMapper mapper) { this.mapper = mapper; }

    // ---------- public entry ----------

    public JsonSchema generate(Type type) {
        return generate(type, new GenerationContext());
    }

    // ---------- dispatch ----------

    private JsonSchema generate(Type type, GenerationContext ctx) {
        Type resolved = ctx.resolve(type);

        if (resolved instanceof Class<?> c)             return generateClass(c, ctx);
        if (resolved instanceof ParameterizedType pt)   return generateParameterized(pt, ctx);
        if (resolved instanceof GenericArrayType gat)   return arrayOf(generate(gat.getGenericComponentType(), ctx));
        if (resolved instanceof TypeVariable<?> tv) {
            // An unbound type variable at generation time means the caller relied on erasure —
            // fail loudly rather than emit a bogus schema.
            throw new UnsupportedTypeException(
                    "Unbound type variable " + tv.getName()
                            + " (declared on " + tv.getGenericDeclaration()
                            + "); pass concrete type arguments.");
        }
        throw new UnsupportedTypeException("Unsupported type: " + resolved);
    }

    // ---------- Class ----------

    private JsonSchema generateClass(Class<?> c, GenerationContext ctx) {
        JsonSchema primitive = primitiveOrNull(c);
        if (primitive != null) return primitive;

        if (c.isArray())                                   return arrayOf(generate(c.getComponentType(), ctx));
        if (c == Object.class)                             throw new UnsupportedTypeException("java.lang.Object is not supported (too vague for the LLM)");
        if (Map.class.isAssignableFrom(c))                 throw rawContainer("Map", c);
        if (Collection.class.isAssignableFrom(c))          throw rawContainer("Collection", c);
        if (c.getName().startsWith("java."))               throw new UnsupportedTypeException("Unsupported JDK type: " + c.getName());
        if (c.isRecord() || isPojo(c))                     return generateStructured(c, null, ctx);
        throw new UnsupportedTypeException("Unsupported class: " + c.getName());
    }

    // ---------- ParameterizedType ----------

    private JsonSchema generateParameterized(ParameterizedType pt, GenerationContext ctx) {
        Class<?> raw = (Class<?>) pt.getRawType();
        Type[] args = pt.getActualTypeArguments();

        if (raw == Optional.class)                         return generate(args[0], ctx);

        if (Collection.class.isAssignableFrom(raw)) {
            // Covers List, Set, Queue, Deque, etc.
            return arrayOf(generate(args[0], ctx));
        }

        if (Map.class.isAssignableFrom(raw)) {
            requireStringKey(args[0], pt);
            return JsonSchema.object().additionalProperties(generate(args[1], ctx)).build();
        }

        return generateStructured(raw, args, ctx);
    }

    // ---------- structured types (record + POJO) ----------

    /**
     * Single source of truth for both records and POJOs, parameterized or not.
     *
     * @param typeArgs actual type arguments if this came from a ParameterizedType, else {@code null}
     */
    private JsonSchema generateStructured(Class<?> raw, Type[] typeArgs, GenerationContext ctx) {
        if (!ctx.enter(raw)) {
            throw new UnsupportedTypeException(
                    "Recursive type not supported: " + raw.getName()
                            + " (JSON Schema $ref is not portable to LLM tool schemas).");
        }
        try {
            GenerationContext child = ctx.withBinding(raw, typeArgs);

            Map<String, JsonSchema> props = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();

            if (raw.isRecord()) {
                for (RecordComponent rc : raw.getRecordComponents()) {
                    addMember(props, required, rc.getName(), rc.getGenericType(), rc.getAnnotations(), child);
                }
            } else {
                for (Field f : raw.getDeclaredFields()) {
                    int mods = f.getModifiers();
                    if (Modifier.isStatic(mods) || Modifier.isTransient(mods)) continue;
                    if (f.isSynthetic()) continue;
                    addMember(props, required, f.getName(), f.getGenericType(), f.getAnnotations(), child);
                }
            }

            return JsonSchema.object()
                    .properties(props)
                    .required(required)
                    .description(raw.getSimpleName())
                    .build();
        } finally {
            ctx.leave(raw);
        }
    }

    private void addMember(Map<String, JsonSchema> props, List<String> required,
                           String name, Type type, Annotation[] annos, GenerationContext ctx) {
        Type resolved = ctx.resolve(type);
        boolean optional = false;
        if (resolved instanceof ParameterizedType pt && pt.getRawType() == Optional.class) {
            optional = true;
            resolved = pt.getActualTypeArguments()[0];
        }
        props.put(name, generate(resolved, ctx));
        if (!optional) required.add(name);
    }

    // ---------- leaves & helpers ----------

    private static JsonSchema primitiveOrNull(Class<?> c) {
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
        if (c == Instant.class || c == LocalDateTime.class || c == OffsetDateTime.class || c == ZonedDateTime.class)
            return JsonSchema.of("string").format("date-time").build();
        if (c == void.class || c == Void.class)
            return JsonSchema.object().description("void; returns {\"ok\":true}").build();
        if (c.isEnum())
            return JsonSchema.of("string").enumValues(
                    Arrays.stream(c.getEnumConstants()).map(Object::toString).toList()).build();
        return null;
    }

    private static JsonSchema arrayOf(JsonSchema items) {
        return JsonSchema.of("array").items(items).build();
    }

    private static UnsupportedTypeException rawContainer(String kind, Class<?> c) {
        return new UnsupportedTypeException(
                "Raw " + kind + " without generic parameters is not supported: " + c.getName());
    }

    private static void requireStringKey(Type keyType, ParameterizedType owner) {
        if (keyType != String.class) {
            throw new UnsupportedTypeException(
                    "Map key must be String for JSON Schema; got " + keyType.getTypeName()
                            + " in " + owner.getTypeName());
        }
    }

    private static boolean isPojo(Class<?> c) {
        if (c.isInterface() || c.isEnum() || c.isPrimitive() || c.isRecord()) return false;
        if (c.getName().startsWith("java.")) return false;
        return !Modifier.isAbstract(c.getModifiers());
    }

    ObjectMapper objectMapper() { return mapper; }
}

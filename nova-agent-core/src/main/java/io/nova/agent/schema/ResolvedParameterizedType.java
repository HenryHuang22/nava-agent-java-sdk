package io.nova.agent.schema;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Objects;

/**
 * Minimal {@link ParameterizedType} implementation used by {@link GenerationContext} when a
 * type has been rewritten in-place (e.g. a {@code List<T>} whose {@code T} has been resolved
 * against an outer binding to {@code List<String>}). We only need equals/hashCode/toString
 * strong enough to work as a schema-cache key later, plus the three accessors.
 */
final class ResolvedParameterizedType implements ParameterizedType {

    private final Class<?> raw;
    private final Type[] args;
    private final Type owner;

    ResolvedParameterizedType(Class<?> raw, Type[] args, Type owner) {
        this.raw = raw;
        this.args = args.clone();
        this.owner = owner;
    }

    @Override public Type[] getActualTypeArguments() { return args.clone(); }
    @Override public Type getRawType()               { return raw; }
    @Override public Type getOwnerType()             { return owner; }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof ParameterizedType other)) return false;
        return raw.equals(other.getRawType())
                && Objects.equals(owner, other.getOwnerType())
                && Arrays.equals(args, other.getActualTypeArguments());
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(args) ^ raw.hashCode() ^ Objects.hashCode(owner);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(raw.getTypeName());
        sb.append('<');
        for (int i = 0; i < args.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(args[i].getTypeName());
        }
        return sb.append('>').toString();
    }
}

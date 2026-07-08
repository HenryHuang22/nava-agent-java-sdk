package io.nova.agent.schema;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Type;
import java.util.Objects;

/**
 * Minimal {@link GenericArrayType} implementation for arrays whose component type has been
 * rewritten by {@link GenerationContext#resolve(Type)}. Not exposed outside the package.
 */
final class ResolvedGenericArrayType implements GenericArrayType {

    private final Type component;

    ResolvedGenericArrayType(Type component) { this.component = component; }

    @Override public Type getGenericComponentType() { return component; }

    @Override
    public boolean equals(Object o) {
        return o instanceof GenericArrayType other
                && Objects.equals(component, other.getGenericComponentType());
    }

    @Override public int hashCode()   { return Objects.hashCode(component); }
    @Override public String toString() { return component.getTypeName() + "[]"; }
}

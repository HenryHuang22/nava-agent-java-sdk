package io.nova.agent.schema;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Carries state shared across the recursive traversal of a Java type:
 *
 * <ul>
 *   <li><b>Bindings</b> — a type-variable → concrete-type map built up as we descend into
 *       parameterized structured types. Bindings compose: a {@code Wrap<Result<T>>} field
 *       inside an outer {@code Foo<String>} sees {@code T → String} via the outer binding
 *       while walking the inner Wrap.</li>
 *   <li><b>Visited</b> — the raw structured classes currently on the descent path, so we
 *       can reject self-references with a clean error rather than blowing the stack.</li>
 * </ul>
 *
 * <p>{@link #resolve(Type)} deep-rewrites a {@link Type} against the current binding —
 * this is the key primitive that turns {@code List<T>} into {@code List<String>} once we
 * know what {@code T} resolves to. Everything downstream only ever needs to handle
 * {@link Class}, {@link ParameterizedType}, or {@link GenericArrayType}.
 *
 * <p>Not thread-safe by design: one context per {@code generate(Type)} invocation.
 */
final class GenerationContext {

    private final Map<String, Type> binding;
    private final Set<Class<?>> visited;

    GenerationContext() {
        this.binding = new HashMap<>();
        this.visited = new HashSet<>();
    }

    /**
     * Bind {@code raw}'s declared type parameters to {@code args} on top of the current binding.
     * Returns a NEW context so callers can safely descend without disturbing sibling branches.
     * Passing {@code null} or empty args returns {@code this} unchanged.
     *
     * @throws UnsupportedTypeException if the argument count doesn't match the declaration
     */
    GenerationContext withBinding(Class<?> raw, Type[] args) {
        if (args == null || args.length == 0) return this;
        TypeVariable<?>[] params = raw.getTypeParameters();
        if (params.length != args.length) {
            throw new UnsupportedTypeException(
                    "Type argument count mismatch for " + raw.getName()
                            + ": declared " + params.length + ", got " + args.length);
        }
        GenerationContext child = new GenerationContext();
        child.binding.putAll(this.binding);
        child.visited.addAll(this.visited);
        for (int i = 0; i < params.length; i++) {
            child.binding.put(qualify(params[i]), resolve(args[i]));
        }
        return child;
    }

    /**
     * Try to enter {@code raw} on the descent path. Returns {@code false} if it's already
     * being generated (cycle). Callers must pair a {@code true} return with {@link #leave}.
     */
    boolean enter(Class<?> raw) { return visited.add(raw); }

    void leave(Class<?> raw)    { visited.remove(raw); }

    /**
     * Deep-resolve any {@link Type} against the current binding.
     * <p>
     * Contract:
     * <ul>
     *   <li>{@link Class} → returned as-is (no type variables to resolve).</li>
     *   <li>{@link TypeVariable} → replaced with its binding, resolved again to handle
     *       {@code T → U → String} chains. If unbound, returned as-is; downstream code
     *       decides whether that is an error.</li>
     *   <li>{@link WildcardType} → replaced with its first upper bound (or {@code Object}),
     *       then resolved. JSON Schema can't express wildcards; we degrade to the bound.</li>
     *   <li>{@link ParameterizedType} → returns a new instance only if any argument actually
     *       changed, otherwise the original — this keeps equals/hashCode stable for callers
     *       that memoize.</li>
     *   <li>{@link GenericArrayType} → resolves the component type.</li>
     * </ul>
     */
    Type resolve(Type t) {
        if (t == null || t instanceof Class<?>) return t;

        if (t instanceof TypeVariable<?> tv) {
            Type bound = binding.get(qualify(tv));
            return bound == null ? tv : resolve(bound);
        }

        if (t instanceof WildcardType wt) {
            Type[] uppers = wt.getUpperBounds();
            return resolve(uppers.length > 0 ? uppers[0] : Object.class);
        }

        if (t instanceof GenericArrayType gat) {
            Type comp = gat.getGenericComponentType();
            Type resolvedComp = resolve(comp);
            return resolvedComp == comp ? gat : new ResolvedGenericArrayType(resolvedComp);
        }

        if (t instanceof ParameterizedType pt) {
            Type[] args = pt.getActualTypeArguments();
            Type[] out = new Type[args.length];
            boolean changed = false;
            for (int i = 0; i < args.length; i++) {
                out[i] = resolve(args[i]);
                if (out[i] != args[i]) changed = true;
            }
            return changed ? new ResolvedParameterizedType((Class<?>) pt.getRawType(), out, pt.getOwnerType()) : pt;
        }

        return t;
    }

    /**
     * A TypeVariable's name is only unique within its generic-declaration site. Two classes
     * can both declare {@code <T>} and they must not collide in the binding map. We qualify
     * with the declaration to keep them apart.
     */
    private static String qualify(TypeVariable<?> tv) {
        return tv.getGenericDeclaration() + "#" + tv.getName();
    }
}

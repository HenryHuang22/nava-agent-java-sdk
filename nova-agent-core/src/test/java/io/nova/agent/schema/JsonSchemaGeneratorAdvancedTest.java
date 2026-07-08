package io.nova.agent.schema;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for scenarios that broke the previous generator:
 * <ul>
 *   <li>Parameterized POJO (not record) → NPE from {@code getRecordComponents()} returning null</li>
 *   <li>{@code Wrap<List<T>>} — inner ParameterizedType with unresolved TypeVariable</li>
 *   <li>Self-referencing type → StackOverflowError</li>
 *   <li>Wildcards, generic arrays, non-String Map keys</li>
 *   <li>Type-argument count mismatch — was silently truncated</li>
 * </ul>
 */
class JsonSchemaGeneratorAdvancedTest {

    // ---------- fixtures ----------

    /** Parameterized POJO (NOT a record) — used to reproduce the original NPE. */
    static class Result<T> {
        T value;
        String message;
    }

    /** Parameterized record with a NESTED type variable inside a container. */
    record Wrap<T>(List<T> items, T single) {}

    /** Doubly nested: List<Result<T>> inside another record. */
    record Envelope<T>(Wrap<Result<T>> wrap) {}

    /** Self-referencing POJO. */
    static class Node {
        String name;
        Node next;
    }

    /** Recursive tree — must fail cleanly, not overflow. */
    static class Tree {
        List<Tree> children;
    }

    record HasWild(List<? extends Integer> nums) {}

    record HasGenericArray<T>(T[] xs) {}

    record HasBadMap(Map<Integer, String> bad) {}

    /** Two unrelated classes both declaring <T> — must not collide in the binding. */
    record OuterT<T>(InnerT<T> inner, T self) {}
    record InnerT<T>(T value) {}

    final JsonSchemaGenerator gen = new JsonSchemaGenerator(new ObjectMapper());

    // ---------- 1. the original NPE ----------

    @Test
    void parameterizedPojoNoLongerNpes() {
        Type t = new TypeRef<Result<String>>() {}.type();
        JsonSchema s = gen.generate(t);
        assertEquals("object", s.type());
        assertEquals("string", s.properties().get("value").type());
        assertEquals("string", s.properties().get("message").type());
        assertTrue(s.required().contains("value"));
        assertTrue(s.required().contains("message"));
    }

    // ---------- 2. deep TypeVariable resolution ----------

    @Test
    void nestedTypeVariableInsideContainer() {
        Type t = new TypeRef<Wrap<String>>() {}.type();
        JsonSchema s = gen.generate(t);
        JsonSchema items = s.properties().get("items");
        assertEquals("array", items.type());
        assertEquals("string", items.items().type(),
                "List<T> where T=String should produce array<string>, not fail on unresolved T");
        assertEquals("string", s.properties().get("single").type());
    }

    @Test
    void doublyNestedGenerics() {
        Type t = new TypeRef<Envelope<Integer>>() {}.type();
        JsonSchema s = gen.generate(t);
        // Envelope { wrap: Wrap<Result<Integer>> }
        JsonSchema wrap = s.properties().get("wrap");
        assertEquals("object", wrap.type());
        // wrap.items : List<Result<Integer>>
        JsonSchema items = wrap.properties().get("items");
        assertEquals("array", items.type());
        JsonSchema resultOfInt = items.items();
        assertEquals("object", resultOfInt.type());
        assertEquals("integer", resultOfInt.properties().get("value").type());
    }

    // ---------- 3. self-reference + cycle ----------

    @Test
    void selfReferenceRejectedCleanly() {
        UnsupportedTypeException ex = assertThrows(UnsupportedTypeException.class,
                () -> gen.generate(Node.class));
        assertTrue(ex.getMessage().contains("Recursive"));
        assertTrue(ex.getMessage().contains("Node"));
    }

    @Test
    void indirectCycleThroughListRejected() {
        UnsupportedTypeException ex = assertThrows(UnsupportedTypeException.class,
                () -> gen.generate(Tree.class));
        assertTrue(ex.getMessage().contains("Recursive"));
    }

    // ---------- 4. wildcards & generic arrays ----------

    @Test
    void wildcardDegradesToUpperBound() {
        // ? extends Integer → Integer → integer schema. The point is we don't NPE on the wildcard.
        JsonSchema s = gen.generate(HasWild.class);
        JsonSchema nums = s.properties().get("nums");
        assertEquals("array", nums.type());
        assertEquals("integer", nums.items().type());
    }

    @Test
    void wildcardWithUnsupportedBoundFailsCleanly() {
        // Bound resolves to CharSequence which has no schema mapping — must fail explicitly.
        assertThrows(UnsupportedTypeException.class,
                () -> gen.generate(new TypeRef<List<? extends CharSequence>>() {}.type()));
    }

    @Test
    void genericArrayResolves() {
        Type t = new TypeRef<HasGenericArray<String>>() {}.type();
        JsonSchema s = gen.generate(t);
        JsonSchema xs = s.properties().get("xs");
        assertEquals("array", xs.type());
        assertEquals("string", xs.items().type());
    }

    // ---------- 5. Map keys ----------

    @Test
    void nonStringMapKeyRejected() {
        UnsupportedTypeException ex = assertThrows(UnsupportedTypeException.class,
                () -> gen.generate(HasBadMap.class));
        assertTrue(ex.getMessage().contains("Map key"), ex.getMessage());
    }

    // ---------- 6. TypeVariable-name collisions ----------

    @Test
    void typeVariablesFromDifferentClassesDoNotCollide() {
        // Both OuterT<T> and InnerT<T> declare <T>. If we didn't qualify TVs by declaring class,
        // the inner InnerT.T binding would silently overwrite OuterT.T.
        Type t = new TypeRef<OuterT<String>>() {}.type();
        JsonSchema s = gen.generate(t);
        assertEquals("string", s.properties().get("self").type());
        assertEquals("string", s.properties().get("inner").properties().get("value").type());
    }

    // ---------- 7. Optional at the top level, not just as a field ----------

    @Test
    void topLevelOptionalUnwrapsToInnerType() {
        Type t = new TypeRef<Optional<String>>() {}.type();
        assertEquals("string", gen.generate(t).type());
    }

    // ---------- 8. Set collapses like List ----------

    @Test
    void setBecomesArray() {
        Type t = new TypeRef<Set<Integer>>() {}.type();
        JsonSchema s = gen.generate(t);
        assertEquals("array", s.type());
        assertEquals("integer", s.items().type());
    }

    // ---------- 9. sanity: raw containers still fail ----------

    @Test
    void rawListRejected() {
        assertThrows(UnsupportedTypeException.class, () -> gen.generate(List.class));
    }

    @Test
    void rawMapRejected() {
        assertThrows(UnsupportedTypeException.class, () -> gen.generate(Map.class));
    }

    // ---------- helper: capture a generic Type at the call site ----------

    /** Poor-man's TypeReference so tests can spell out concrete generic Types. */
    static abstract class TypeRef<T> {
        Type type() {
            return ((ParameterizedType) getClass().getGenericSuperclass()).getActualTypeArguments()[0];
        }
    }
}

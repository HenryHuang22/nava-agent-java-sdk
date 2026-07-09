package io.nova.agent.spring.context;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextPropagationRegistrarTest {

    private ThreadLocalAccessor<String> acc(String key) {
        return new ThreadLocalAccessor<>() {
            public Object key() { return key; }
            public String getValue() { return null; }
            public void setValue(String v) { }
            public void setValue() { }
        };
    }

    private boolean registered(String key) {
        return ContextRegistry.getInstance().getThreadLocalAccessors().stream()
                .anyMatch(a -> key.equals(a.key()));
    }

    @Test
    void registersAllSuppliedAccessorsIntoGlobalRegistry() {
        String k1 = "nova.test.registrar.k1";
        String k2 = "nova.test.registrar.k2";
        var captured = new AtomicReference<>(List.<ThreadLocalAccessor<?>>of(acc(k1), acc(k2)));
        var reg = new ContextPropagationRegistrar(captured::get);

        reg.afterSingletonsInstantiated();
        try {
            assertTrue(registered(k1));
            assertTrue(registered(k2));
        } finally {
            ContextRegistry.getInstance().removeThreadLocalAccessor(k1);
            ContextRegistry.getInstance().removeThreadLocalAccessor(k2);
        }
    }

    @Test
    void doesNotRegisterWhenSupplierEmpty() {
        var reg = new ContextPropagationRegistrar(List::of);
        String ghost = "nova.test.registrar.ghost";
        reg.afterSingletonsInstantiated();
        assertFalse(registered(ghost));
    }

    @Test
    void destroyDeregistersPreviouslyRegisteredAccessors() {
        String k1 = "nova.test.registrar.dereg1";
        String k2 = "nova.test.registrar.dereg2";
        var reg = new ContextPropagationRegistrar(
                () -> List.<ThreadLocalAccessor<?>>of(acc(k1), acc(k2)));
        try {
            reg.afterSingletonsInstantiated();
            assertTrue(registered(k1));
            assertTrue(registered(k2));
            reg.destroy();
            assertFalse(registered(k1));
            assertFalse(registered(k2));
        } finally {
            // belt-and-suspenders: ensure no leak if an assertion fails before destroy()
            ContextRegistry.getInstance().removeThreadLocalAccessor(k1);
            ContextRegistry.getInstance().removeThreadLocalAccessor(k2);
        }
    }
}

package io.nova.agent.spring.context;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import org.springframework.beans.factory.SmartInitializingSingleton;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * Registers every {@link ThreadLocalAccessor} bean in the application context into the global
 * {@link ContextRegistry}, so {@code ContextSnapshotFactory.captureAll()} (used by the executor)
 * sees them when snapshotting the request thread's thread-locals.
 *
 * <p>The accessor collection is resolved lazily inside {@link #afterSingletonsInstantiated()} so
 * that accessor beans created anywhere in the context — Nova's built-in
 * {@link SecurityContextThreadLocalAccessor} and any user-declared ones — are present.
 */
public class ContextPropagationRegistrar implements SmartInitializingSingleton {

    private final Supplier<Collection<ThreadLocalAccessor<?>>> accessors;

    public ContextPropagationRegistrar(Supplier<Collection<ThreadLocalAccessor<?>>> accessors) {
        this.accessors = accessors;
    }

    @Override
    public void afterSingletonsInstantiated() {
        ContextRegistry registry = ContextRegistry.getInstance();
        for (ThreadLocalAccessor<?> accessor : accessors.get()) {
            registry.registerThreadLocalAccessor(accessor);
        }
    }
}

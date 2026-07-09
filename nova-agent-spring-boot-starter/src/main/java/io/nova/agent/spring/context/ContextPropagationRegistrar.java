package io.nova.agent.spring.context;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.SmartInitializingSingleton;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

/**
 * Registers every {@link ThreadLocalAccessor} bean in the application context into the global
 * {@link ContextRegistry}, so {@code ContextSnapshotFactory.captureAll()} (used by the executor)
 * sees them when snapshotting the request thread's thread-locals.
 *
 * <p>The accessor collection is resolved lazily inside {@link #afterSingletonsInstantiated()} so
 * that accessor beans created anywhere in the context — Nova's built-in
 * {@link SecurityContextThreadLocalAccessor} and any user-declared ones — are present.
 *
 * <p>Owns the registry mutation symmetrically: registers on
 * {@link #afterSingletonsInstantiated()} and deregisters on {@link #destroy()}, so a context
 * refresh or close does not leave stale accessors in the JVM-global {@link ContextRegistry}.
 */
public class ContextPropagationRegistrar implements SmartInitializingSingleton, DisposableBean {

    private final Supplier<Collection<ThreadLocalAccessor<?>>> accessors;
    private final List<ThreadLocalAccessor<?>> registered = new ArrayList<>();

    public ContextPropagationRegistrar(Supplier<Collection<ThreadLocalAccessor<?>>> accessors) {
        this.accessors = accessors;
    }

    @Override
    public void afterSingletonsInstantiated() {
        ContextRegistry registry = ContextRegistry.getInstance();
        for (ThreadLocalAccessor<?> accessor : accessors.get()) {
            registry.registerThreadLocalAccessor(accessor);
            registered.add(accessor);
        }
    }

    @Override
    public void destroy() {
        ContextRegistry registry = ContextRegistry.getInstance();
        for (ThreadLocalAccessor<?> accessor : registered) {
            registry.removeThreadLocalAccessor(String.valueOf(accessor.key()));
        }
        registered.clear();
    }
}

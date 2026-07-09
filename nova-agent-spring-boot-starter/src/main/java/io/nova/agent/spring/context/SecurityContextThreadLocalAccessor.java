package io.nova.agent.spring.context;

import io.micrometer.context.ThreadLocalAccessor;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Bridges Spring Security's {@link SecurityContextHolder} (a thread-local on the servlet stack)
 * into Nova's context-propagation snapshot, so skills executing on the executor's pool threads
 * observe the same authenticated principal as the request thread.
 *
 * <p>Registered only when {@code spring-security} is on the classpath (see auto-configuration);
 * the class itself is then never loaded in apps without Spring Security.
 */
public class SecurityContextThreadLocalAccessor implements ThreadLocalAccessor<SecurityContext> {

    public static final String KEY = "nova.security.context";

    @Override
    public Object key() {
        return KEY;
    }

    @Override
    public SecurityContext getValue() {
        return SecurityContextHolder.getContext();
    }

    @Override
    public void setValue(SecurityContext value) {
        SecurityContextHolder.setContext(value);
    }

    @Override
    public void setValue() {
        SecurityContextHolder.clearContext();
    }
}

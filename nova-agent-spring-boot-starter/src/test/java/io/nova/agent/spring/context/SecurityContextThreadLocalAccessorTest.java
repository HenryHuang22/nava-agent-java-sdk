package io.nova.agent.spring.context;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SecurityContextThreadLocalAccessorTest {

    private final SecurityContextThreadLocalAccessor accessor = new SecurityContextThreadLocalAccessor();

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void keyIsNovaScoped() {
        assertEquals("nova.security.context", accessor.key());
    }

    @Test
    void getValueReturnsHolderContext() {
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertNull(accessor.getValue().getAuthentication());
    }

    @Test
    void setValueWritesToHolder() {
        SecurityContext sc = new SecurityContextImpl(
                new TestingAuthenticationToken("alice", "pw", "ROLE_USER"));
        accessor.setValue(sc);
        assertSame(sc, SecurityContextHolder.getContext());
        assertEquals("alice", SecurityContextHolder.getContext().getAuthentication().getName());
    }

    @Test
    void noArgSetValueClearsHolder() {
        SecurityContextHolder.setContext(new SecurityContextImpl(
                new TestingAuthenticationToken("alice", "pw", "ROLE_USER")));
        accessor.setValue();
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}

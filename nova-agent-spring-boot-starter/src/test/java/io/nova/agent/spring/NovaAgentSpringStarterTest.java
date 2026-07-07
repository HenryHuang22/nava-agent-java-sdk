package io.nova.agent.spring;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NovaAgentSpringStarterTest {
    @Test
    void moduleNameReturnsStarter() {
        assertEquals("nova-agent-spring-boot-starter", NovaAgentSpringStarter.moduleName());
    }
}

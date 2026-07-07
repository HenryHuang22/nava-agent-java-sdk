package io.nova.agent;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NovaAgentCoreTest {
    @Test
    void moduleNameReturnsCore() {
        assertEquals("nova-agent-core", NovaAgentCore.moduleName());
    }
}

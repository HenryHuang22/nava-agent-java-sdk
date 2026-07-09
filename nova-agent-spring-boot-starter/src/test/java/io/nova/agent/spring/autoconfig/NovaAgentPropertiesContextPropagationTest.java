package io.nova.agent.spring.autoconfig;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NovaAgentPropertiesContextPropagationTest {

    @Test
    void contextPropagationEnabledByDefault() {
        NovaAgentProperties props = new NovaAgentProperties();
        assertTrue(props.getContextPropagation().isEnabled(),
                "nova.agent.context-propagation.enabled must default to true");
    }

    @Test
    void contextPropagationCanBeDisabled() {
        NovaAgentProperties props = new NovaAgentProperties();
        props.getContextPropagation().setEnabled(false);
        assertFalse(props.getContextPropagation().isEnabled());
    }
}

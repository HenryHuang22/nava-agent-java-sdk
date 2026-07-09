package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.context.ContextRegistry;
import io.nova.agent.spring.context.ContextPropagationRegistrar;
import io.nova.agent.spring.context.SecurityContextThreadLocalAccessor;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest(classes = {
        NovaAgentAutoConfiguration.class,
        ContextPropagationDisabledAutoConfigTest.Config.class
}, properties = {"nova.agent.logging.enabled=false", "nova.agent.context-propagation.enabled=false"})
class ContextPropagationDisabledAutoConfigTest {

    @Autowired(required = false) SecurityContextThreadLocalAccessor securityAccessor;
    @Autowired(required = false) ContextPropagationRegistrar registrar;

    private boolean registered(String key) {
        return ContextRegistry.getInstance().getThreadLocalAccessors().stream()
                .anyMatch(a -> key.equals(a.key()));
    }

    @Test
    void noAccessorOrRegistrarWhenDisabled() {
        assertNull(securityAccessor);
        assertNull(registrar);
        assertFalse(registered(SecurityContextThreadLocalAccessor.KEY),
                "global ContextRegistry must not carry the security accessor when disabled");
    }

    @TestConfiguration
    static class Config {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }

        @Bean
        ChatClient.Builder chatClientBuilder() {
            ChatClient.Builder builder = Mockito.mock(ChatClient.Builder.class);
            Mockito.when(builder.build()).thenReturn(Mockito.mock(ChatClient.class));
            return builder;
        }
    }
}

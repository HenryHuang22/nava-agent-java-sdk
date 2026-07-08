package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.context.ContextRegistry;
import io.nova.agent.service.AgentService;
import io.nova.agent.spring.context.ContextPropagationRegistrar;
import io.nova.agent.spring.context.SecurityContextThreadLocalAccessor;
import io.nova.agent.spring.executor.SpringAiAgentExecutor;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = {
        NovaAgentAutoConfiguration.class,
        ContextPropagationAutoConfigTest.Config.class
}, properties = "nova.agent.logging.enabled=false")
class ContextPropagationAutoConfigTest {

    @Autowired AgentService agentService;
    @Autowired SpringAiAgentExecutor executor;
    @Autowired(required = false) SecurityContextThreadLocalAccessor securityAccessor;
    @Autowired(required = false) ContextPropagationRegistrar registrar;

    private boolean registered(String key) {
        return ContextRegistry.getInstance().getThreadLocalAccessors().stream()
                .anyMatch(a -> key.equals(a.key()));
    }

    @Test
    void wiresAccessorAndRegistrarAndFlagByDefault() {
        assertNotNull(agentService);
        assertNotNull(securityAccessor, "SecurityContext accessor must register when spring-security is present");
        assertNotNull(registrar);
        assertTrue(executor.contextPropagation(),
                "executor must be built with contextPropagation=true by default");
        assertTrue(registered(SecurityContextThreadLocalAccessor.KEY),
                "registrar must have pushed the accessor into the global ContextRegistry");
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

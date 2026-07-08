package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest(classes = {
        NovaAgentAutoConfiguration.class,
        ContextPropagationDisabledAutoConfigTest.Config.class
}, properties = {"nova.agent.logging.enabled=false", "nova.agent.context-propagation.enabled=false"})
class ContextPropagationDisabledAutoConfigTest {

    @Autowired SpringAiAgentExecutor executor;
    @Autowired(required = false) SecurityContextThreadLocalAccessor securityAccessor;
    @Autowired(required = false) ContextPropagationRegistrar registrar;

    @Test
    void noAccessorOrRegistrarWhenDisabled() {
        assertNull(securityAccessor);
        assertNull(registrar);
        assertFalse(executor.contextPropagation());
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

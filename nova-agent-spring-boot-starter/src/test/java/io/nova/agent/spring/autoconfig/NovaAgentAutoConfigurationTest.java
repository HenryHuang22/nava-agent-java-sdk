package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.Param;
import io.nova.agent.service.AgentService;
import io.nova.agent.spring.scan.SkillBeanPostProcessor;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Service;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = {
        NovaAgentAutoConfiguration.class,
        NovaAgentAutoConfigurationTest.SkillsConfig.class,
        NovaAgentAutoConfigurationTest.ChatClientConfig.class
}, properties = "nova.agent.logging.enabled=false")
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
class NovaAgentAutoConfigurationTest {

    @Autowired AgentService agentService;
    @Autowired SkillBeanPostProcessor scanner;

    @Test
    void wiresAgentServiceAndRegistersSkills() {
        assertNotNull(agentService);
        assertTrue(scanner.getDescriptors().stream().anyMatch(d -> d.name().equals("ping")));
    }

    @TestConfiguration
    static class SkillsConfig {
        @Bean DummySkills dummySkills() { return new DummySkills(); }
    }

    @TestConfiguration
    static class ChatClientConfig {
        @Bean
        ObjectMapper objectMapper() { return new ObjectMapper(); }

        @Bean
        ChatClient.Builder chatClientBuilder() {
            ChatClient.Builder builder = Mockito.mock(ChatClient.Builder.class);
            ChatClient client = Mockito.mock(ChatClient.class);
            Mockito.when(builder.build()).thenReturn(client);
            return builder;
        }
    }

    @Service
    static class DummySkills {
        @AgentSkill(description = "ping")
        public String ping(@Param(description = "msg") String msg) { return "pong:" + msg; }
    }
}

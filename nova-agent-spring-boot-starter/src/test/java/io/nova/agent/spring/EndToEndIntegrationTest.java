package io.nova.agent.spring;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.Param;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.AgentService;
import io.nova.agent.session.Message;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolCallDto;
import io.nova.agent.spring.executor.llm.ToolSpec;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

@SpringBootTest(classes = {
        io.nova.agent.spring.autoconfig.NovaAgentAutoConfiguration.class,
        EndToEndIntegrationTest.TestConfig.class
}, properties = "nova.agent.logging.enabled=false")
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
class EndToEndIntegrationTest {

    @Autowired
    AgentService agentService;

    @Test
    void chatInvokesSkillAndReturnsFinalAnswer() {
        List<AgentEvent> events = agentService.streamChat("sid", "add 4 and 5")
                .collectList().block(Duration.ofSeconds(5));
        assertFalse(events == null || events.isEmpty(), "expected at least one event");
        AgentEvent last = events.get(events.size() - 1);
        AgentEvent.Finished finished = assertInstanceOf(AgentEvent.Finished.class, last);
        assertEquals("The sum is 9", finished.finalAnswer());
    }

    @Service
    static class MathSkills {
        @AgentSkill(description = "add two integers")
        public int add(@Param(description = "a") int a, @Param(description = "b") int b) {
            return a + b;
        }
    }

    @TestConfiguration
    static class TestConfig {
        @Bean
        MathSkills mathSkills() {
            return new MathSkills();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        ChatClient.Builder chatClientBuilder() {
            ChatClient.Builder builder = Mockito.mock(ChatClient.Builder.class);
            ChatClient client = Mockito.mock(ChatClient.class);
            Mockito.when(builder.build()).thenReturn(client);
            return builder;
        }

        @Bean
        @Primary
        LlmClient scriptedLlm() {
            return new LlmClient() {
                int i = 0;

                @Override
                public LlmResponse call(String systemPrompt, List<Message> history, String userInput,
                                        List<ToolSpec> tools) {
                    if (i++ == 0) {
                        return new LlmResponse(
                                "ok",
                                List.of(new ToolCallDto("1", "add", Map.of("a", 4, "b", 5))),
                                5, 5);
                    }
                    return new LlmResponse("The sum is 9", List.of(), 5, 5);
                }
            };
        }
    }
}

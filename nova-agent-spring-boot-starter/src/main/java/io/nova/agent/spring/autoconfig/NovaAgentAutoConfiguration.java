package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.nova.agent.event.AgentEventListener;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.service.AgentService;
import io.nova.agent.service.DefaultAgentService;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spi.SkillGuard;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.executor.SpringAiAgentExecutor;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.RetryableLlmClient;
import io.nova.agent.spring.executor.llm.SpringAiLlmClient;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import io.nova.agent.spring.observability.MetricsAgentEventListener;
import io.nova.agent.spring.scan.SkillBeanPostProcessor;
import io.nova.agent.spring.session.InMemorySessionStore;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
@EnableConfigurationProperties(NovaAgentProperties.class)
public class NovaAgentAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JsonSchemaGenerator novaSchemaGenerator(ObjectMapper mapper) {
        return new JsonSchemaGenerator(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public static SkillBeanPostProcessor novaSkillBeanPostProcessor(ObjectMapper mapper, JsonSchemaGenerator gen) {
        return new SkillBeanPostProcessor(mapper, gen);
    }

    @Bean
    @ConditionalOnMissingBean
    public SkillRegistry novaSkillRegistry(SkillBeanPostProcessor scanner) {
        return new InMemorySkillRegistry(scanner.getDescriptors());
    }

    @Bean
    @ConditionalOnMissingBean
    public SessionStore novaSessionStore(NovaAgentProperties props) {
        return new InMemorySessionStore(props.getSession().getMaxMessages(), props.getSession().getTtl());
    }

    @Bean
    @ConditionalOnMissingBean
    public SkillGuard novaSkillGuard() {
        return new AllowAllSkillGuard();
    }

    @Bean
    @ConditionalOnMissingBean
    public LlmClient novaLlmClient(ChatClient.Builder chatClientBuilder, ObjectMapper mapper) {
        return new SpringAiLlmClient(chatClientBuilder.build(), mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentExecutor novaAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                           SkillGuard guard, List<AgentEventListener> listeners,
                                           NovaAgentProperties props) {
        return new SpringAiAgentExecutor(
                new RetryableLlmClient(llm), registry, sessions, guard, listeners,
                props.getSystemPrompt(), props.getMaxTurns(), props.getParallelToolCalls(),
                props.getTool().getTimeout().toMillis());
    }

    @Bean
    @ConditionalOnMissingBean(name = "novaLoggingListener")
    public AgentEventListener novaLoggingListener(NovaAgentProperties props) {
        return new LoggingAgentEventListener(props.getLogging().isEnabled());
    }

    @Bean
    @ConditionalOnMissingBean(name = "novaMetricsListener")
    public AgentEventListener novaMetricsListener(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        MeterRegistry reg = meterRegistryProvider.getIfAvailable();
        if (reg == null) return new AgentEventListener() {};
        return new MetricsAgentEventListener(reg);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentService novaAgentService(AgentExecutor executor, SessionStore sessions) {
        return new DefaultAgentService(executor, sessions);
    }
}

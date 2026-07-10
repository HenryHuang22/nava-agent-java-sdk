package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.context.ThreadLocalAccessor;
import io.micrometer.core.instrument.MeterRegistry;
import io.nova.agent.event.AgentEventListener;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.service.AgentService;
import io.nova.agent.service.DefaultAgentService;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spi.SkillGuard;
import io.nova.agent.spring.context.ContextPropagationRegistrar;
import io.nova.agent.spring.context.SecurityContextThreadLocalAccessor;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.executor.SpringAiAgentExecutor;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.RetryableLlmClient;
import io.nova.agent.spring.executor.llm.SpringAiLlmClient;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import io.nova.agent.spring.observability.MetricsAgentEventListener;
import io.nova.agent.spring.scan.SkillBeanPostProcessor;
import io.nova.agent.spring.scan.LazySkillRegistry;
import io.nova.agent.spring.session.InMemorySessionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.stream.Collectors;

@Configuration
@EnableConfigurationProperties(NovaAgentProperties.class)
public class NovaAgentAutoConfiguration {
    private static final Logger log = LoggerFactory.getLogger(NovaAgentAutoConfiguration.class);

    /**
     * Jackson 2 ({@code com.fasterxml}) {@link ObjectMapper} for Nova's schema generation and
     * skill invocation. Spring Boot 4 switched its own Jackson auto-configuration to Jackson 3
     * ({@code tools.jackson}), a different type, so a non-test application has no
     * {@code com.fasterxml.jackson.databind.ObjectMapper} bean. We resolve one via
     * {@link ObjectProvider}: use the application's unique Jackson 2 {@code ObjectMapper} if it
     * provides exactly one, otherwise fall back to a plain {@code new ObjectMapper()}. This
     * backs off correctly in tests (which supply their own) without an ambiguous bean.
     */
    private static com.fasterxml.jackson.databind.ObjectMapper resolveObjectMapper(
            ObjectProvider<com.fasterxml.jackson.databind.ObjectMapper> provider) {
        return provider.getIfUnique(com.fasterxml.jackson.databind.ObjectMapper::new);
    }

    @Bean
    @ConditionalOnMissingBean
    public JsonSchemaGenerator novaSchemaGenerator(
            ObjectProvider<com.fasterxml.jackson.databind.ObjectMapper> mapperProvider) {
        return new JsonSchemaGenerator(resolveObjectMapper(mapperProvider));
    }

    @Bean
    @ConditionalOnMissingBean
    public static SkillBeanPostProcessor novaSkillBeanPostProcessor(
            ObjectProvider<com.fasterxml.jackson.databind.ObjectMapper> mapperProvider,
            JsonSchemaGenerator gen) {
        return new SkillBeanPostProcessor(resolveObjectMapper(mapperProvider), gen);
    }

    @Bean
    @ConditionalOnMissingBean
    public SkillRegistry novaSkillRegistry(SkillBeanPostProcessor scanner) {
        // Lazy: re-reads scanner.getDescriptors() on each call. novaSkillRegistry is created
        // during singleton pre-instantiation, before all @AgentSkill beans are post-processed,
        // so an eager snapshot would be incomplete. See LazySkillRegistry.
        return new LazySkillRegistry(scanner);
    }

    /**
     * Logs the discovered skills once the application is ready, so the decision chain is
     * traceable from startup. Runs after every skill bean has been post-processed, so
     * {@link SkillBeanPostProcessor#getDescriptors()} is complete.
     */
    @Bean
    @ConditionalOnMissingBean(name = "novaSkillRegistrationLogger")
    public ApplicationListener<ApplicationReadyEvent> novaSkillRegistrationLogger(SkillRegistry registry) {
        return event -> {
            var all = registry.all();
            String names = all.stream().map(SkillDescriptor::name).collect(Collectors.joining(", "));
            log.info("Nova Agent registered {} skill(s): [{}]", all.size(), names);
        };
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
    public LlmClient novaLlmClient(ChatClient.Builder chatClientBuilder,
                                   ObjectProvider<com.fasterxml.jackson.databind.ObjectMapper> mapperProvider) {
        return new SpringAiLlmClient(chatClientBuilder.build(), resolveObjectMapper(mapperProvider));
    }

    @Bean
    @ConditionalOnMissingBean
    public io.nova.agent.pack.SkillManifestParser novaSkillManifestParser() {
        return new io.nova.agent.pack.SkillManifestParser();
    }

    @Bean
    @ConditionalOnMissingBean
    public io.nova.agent.pack.SkillPackValidator novaSkillPackValidator() {
        return new io.nova.agent.pack.SkillPackValidator();
    }

    @Bean
    @ConditionalOnMissingBean
    public io.nova.agent.pack.ClasspathSkillMdDiscoverer novaClasspathSkillMdDiscoverer() {
        return new io.nova.agent.spring.pack.PatternResolverDiscoverer();
    }

    @Bean
    @ConditionalOnMissingBean
    public io.nova.agent.pack.SkillPackRegistry novaSkillPackRegistry(
            NovaAgentProperties props,
            io.nova.agent.pack.SkillManifestParser parser,
            io.nova.agent.pack.SkillPackValidator validator,
            io.nova.agent.pack.ClasspathSkillMdDiscoverer discoverer) {
        // Structural validation only here (loadAll(false)). `uses` validation is deferred to
        // novaSkillPackUsesValidator, which runs after all @AgentSkill beans are post-processed
        // — the atomic registry is incomplete during this bean's construction.
        io.nova.agent.pack.SkillPackLoader loader = new io.nova.agent.pack.SkillPackLoader(
                props.getSkills().getPaths(), parser, validator, null, discoverer);
        return new io.nova.agent.pack.InMemorySkillPackRegistry(loader.loadAll(false));
    }

    /**
     * Validates each pack's {@code uses} against the atomic {@link SkillRegistry} after all
     * singletons are instantiated (so every {@code @AgentSkill} bean has been post-processed
     * and the lazy registry is complete). Throwing here aborts context refresh — fail-fast at
     * boot, with an accurate registry.
     */
    @Bean
    @ConditionalOnMissingBean(name = "novaSkillPackUsesValidator")
    public org.springframework.beans.factory.SmartInitializingSingleton novaSkillPackUsesValidator(
            io.nova.agent.pack.SkillPackRegistry packs, SkillRegistry atomicRegistry,
            io.nova.agent.pack.SkillPackValidator validator) {
        return () -> {
            for (io.nova.agent.pack.SkillPack pack : packs.all()) {
                validator.validateUses(pack, atomicRegistry);
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public io.nova.agent.spring.pack.LoadSkillTool novaLoadSkillTool(io.nova.agent.pack.SkillPackRegistry packs) {
        return new io.nova.agent.spring.pack.LoadSkillTool(packs);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.nova.agent.spring.pack.SkillPromptAssembler novaSkillPromptAssembler(io.nova.agent.pack.SkillPackRegistry packs) {
        return new io.nova.agent.spring.pack.SkillPromptAssembler(packs);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentExecutor novaAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                           SkillGuard guard, List<AgentEventListener> listeners,
                                           ObjectProvider<com.fasterxml.jackson.databind.ObjectMapper> mapperProvider,
                                           NovaAgentProperties props,
                                           io.nova.agent.spring.pack.SkillPromptAssembler assembler,
                                           io.nova.agent.spring.pack.LoadSkillTool loadTool) {
        return new SpringAiAgentExecutor(
                new RetryableLlmClient(llm), registry, sessions, guard, listeners, resolveObjectMapper(mapperProvider),
                props.getSystemPrompt(), props.getMaxTurns(), props.getParallelToolCalls(),
                props.getTool().getTimeout().toMillis(),
                props.getContextPropagation().isEnabled(),
                assembler, loadTool);
    }

    @Bean
    @ConditionalOnMissingBean(name = "novaLoggingListener")
    public AgentEventListener novaLoggingListener(NovaAgentProperties props) {
        return new LoggingAgentEventListener(props.getLogging().isEnabled());
    }

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnMissingBean(name = "novaMetricsListener")
    public AgentEventListener novaMetricsListener(MeterRegistry meterRegistry) {
        return new MetricsAgentEventListener(meterRegistry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentService novaAgentService(AgentExecutor executor, SessionStore sessions) {
        return new DefaultAgentService(executor, sessions);
    }

    /**
     * Conditional registration of the built-in {@link SecurityContextThreadLocalAccessor}.
     * Isolated in its own {@code @Configuration} so that this class is never loaded when
     * spring-security is absent — the {@code @ConditionalOnClass} is evaluated via ASM without
     * loading the bytecode that references {@code SecurityContextHolder}.
     */
    @Configuration
    @ConditionalOnClass(name = "org.springframework.security.core.context.SecurityContextHolder")
    @ConditionalOnProperty(prefix = "nova.agent.context-propagation", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public static class SecurityContextAccessorAutoConfiguration {
        @Bean
        public SecurityContextThreadLocalAccessor novaSecurityContextThreadLocalAccessor() {
            return new SecurityContextThreadLocalAccessor();
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "nova.agent.context-propagation", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public ContextPropagationRegistrar novaContextPropagationRegistrar(
            ObjectProvider<ThreadLocalAccessor<?>> accessors) {
        return new ContextPropagationRegistrar(() -> accessors.orderedStream().toList());
    }
}

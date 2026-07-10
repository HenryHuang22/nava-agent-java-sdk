package io.nova.agent.spring.autoconfig;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "nova.agent")
public class NovaAgentProperties {
    private int maxTurns = 8;
    private int parallelToolCalls = 8;
    private String systemPrompt = "You are a helpful Nova Agent. Call skills when needed.";
    private final Session session = new Session();
    private final Streaming streaming = new Streaming();
    private final Executor executor = new Executor();
    private final Tool tool = new Tool();
    private final Logging logging = new Logging();
    private final ContextPropagation contextPropagation = new ContextPropagation();
    private final Skills skills = new Skills();

    public int getMaxTurns() { return maxTurns; }
    public void setMaxTurns(int v) { this.maxTurns = v; }
    public int getParallelToolCalls() { return parallelToolCalls; }
    public void setParallelToolCalls(int v) { this.parallelToolCalls = v; }
    public String getSystemPrompt() { return systemPrompt; }
    public void setSystemPrompt(String v) { this.systemPrompt = v; }
    public Session getSession() { return session; }
    public Streaming getStreaming() { return streaming; }
    public Executor getExecutor() { return executor; }
    public Tool getTool() { return tool; }
    public Logging getLogging() { return logging; }
    public ContextPropagation getContextPropagation() { return contextPropagation; }
    public Skills getSkills() { return skills; }

    public static class Session {
        private String store = "in-memory";
        private Duration ttl = Duration.ofMinutes(30);
        private int maxMessages = 50;
        public String getStore() { return store; }
        public void setStore(String v) { this.store = v; }
        public Duration getTtl() { return ttl; }
        public void setTtl(Duration v) { this.ttl = v; }
        public int getMaxMessages() { return maxMessages; }
        public void setMaxMessages(int v) { this.maxMessages = v; }
    }

    public static class Streaming {
        private boolean enabled = true;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
    }

    public static class Executor {
        private int threadPoolSize = 16;
        public int getThreadPoolSize() { return threadPoolSize; }
        public void setThreadPoolSize(int v) { this.threadPoolSize = v; }
    }

    public static class Tool {
        private Duration timeout = Duration.ofSeconds(30);
        public Duration getTimeout() { return timeout; }
        public void setTimeout(Duration v) { this.timeout = v; }
    }

    public static class Logging {
        private boolean enabled = true;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
    }

    public static class ContextPropagation {
        private boolean enabled = true;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
    }

    public static class Skills {
        private java.util.List<String> paths = new java.util.ArrayList<>(java.util.List.of("classpath:META-INF/skills/"));
        public java.util.List<String> getPaths() { return paths; }
        public void setPaths(java.util.List<String> v) { this.paths = v; }
    }
}

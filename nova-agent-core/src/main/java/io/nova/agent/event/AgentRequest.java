package io.nova.agent.event;

public record AgentRequest(String sessionId, String prompt, AgentContext context) {
    public static Builder builder() { return new Builder(); }
    public static final class Builder {
        private String sessionId, prompt;
        private final java.util.Map<String, Object> attrs = new java.util.HashMap<>();
        public Builder sessionId(String s) { this.sessionId = s; return this; }
        public Builder prompt(String p) { this.prompt = p; return this; }
        public Builder attribute(String k, Object v) { attrs.put(k, v); return this; }
        public AgentRequest build() {
            return new AgentRequest(sessionId, prompt, new AgentContext(sessionId, attrs));
        }
    }
}

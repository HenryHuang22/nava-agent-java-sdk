package io.nova.agent.event;

public interface AgentEventListener {
    default void onEvent(AgentEvent event, AgentContext ctx) {}
}

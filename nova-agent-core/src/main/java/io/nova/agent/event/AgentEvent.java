package io.nova.agent.event;

import io.nova.agent.service.TokenUsage;

import java.util.List;
import java.util.Map;

public sealed interface AgentEvent {
    record TokenDelta(String text) implements AgentEvent {}
    record AssistantMessage(String content, List<ToolCallInfo> toolCalls) implements AgentEvent {}
    record ToolCallStart(String id, String skillName, Map<String, Object> args) implements AgentEvent {}
    record ToolCallEnd(String id, String skillName, Object result, Throwable error, long durationMs) implements AgentEvent {}
    record Finished(String finalAnswer, int turns, TokenUsage usage) implements AgentEvent {}
    record Failed(String reason, Throwable cause) implements AgentEvent {}
    record Cancelled() implements AgentEvent {}

    record ToolCallInfo(String id, String name, Map<String, Object> args) {}
}

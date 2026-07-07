package io.nova.agent.session;

import java.util.List;

public record Message(Role role, String content, List<ToolObservation> toolResults) {
    public Message(Role role, String content) { this(role, content, List.of()); }
    public record ToolObservation(String toolCallId, String skillName, String content, boolean error) {}
}

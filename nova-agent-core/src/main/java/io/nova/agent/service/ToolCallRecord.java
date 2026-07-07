package io.nova.agent.service;

import java.util.Map;

public record ToolCallRecord(String skillName, Map<String, Object> args, boolean success, long durationMs) {}

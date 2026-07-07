package io.nova.agent.spring.executor.llm;

import java.util.Map;

public record ToolCallDto(String id, String name, Map<String, Object> args) {}

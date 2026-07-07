package io.nova.agent.spring.executor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;

public record ToolObservation(boolean error, String type, String skill, String message, String hint) {
    private static final ObjectMapper M = new ObjectMapper();

    public static ToolObservation ok(String skill, Object result) {
        return new ToolObservation(false, "OK", skill, toJson(result), null);
    }
    public static ToolObservation skillException(String skill, Throwable t) {
        return new ToolObservation(true, "SKILL_EXCEPTION", skill, msg(t),
                "Decide whether to retry with different arguments or report failure.");
    }
    public static ToolObservation invalidArgs(String skill, Throwable t) {
        return new ToolObservation(true, "INVALID_ARGUMENTS", skill, msg(t),
                "Check the argument types against the schema and retry.");
    }
    public static ToolObservation denied(String skill, String reason) {
        return new ToolObservation(true, "SKILL_DENIED", skill, reason,
                "This skill is not permitted in the current context; choose another approach.");
    }
    public static ToolObservation timeout(String skill) {
        return new ToolObservation(true, "TIMEOUT", skill, "Skill did not complete within the timeout",
                "The skill may be slow; consider a different approach.");
    }

    public String render() {
        try {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("error", error);
            m.put("type", type);
            m.put("skill", skill);
            m.put("message", message);
            if (hint != null) m.put("hint", hint);
            return M.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            return "{\"error\":true,\"type\":\"" + type + "\",\"skill\":\"" + skill + "\"}";
        }
    }

    private static String msg(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
    private static String toJson(Object o) {
        try { return M.writeValueAsString(o); } catch (JsonProcessingException e) { return String.valueOf(o); }
    }
}

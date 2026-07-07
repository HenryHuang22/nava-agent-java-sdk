package io.nova.agent.spring.event;

import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LoggingAgentEventListener implements AgentEventListener {
    private static final Logger log = LoggerFactory.getLogger(LoggingAgentEventListener.class);
    private final boolean enabled;

    public LoggingAgentEventListener(boolean enabled) { this.enabled = enabled; }

    @Override
    public void onEvent(AgentEvent event, AgentContext ctx) {
        if (!enabled) return;
        try {
            if (event instanceof AgentEvent.ToolCallEnd t) {
                log.info("[session={} turn=?] Tool call skill={} -> {} duration={}ms",
                        ctx.sessionId(), t.skillName(),
                        t.error() == null ? "success" : "error:" + t.error().getClass().getSimpleName(),
                        t.durationMs());
            } else if (event instanceof AgentEvent.Finished f) {
                log.info("[session={}] Finished turns={} tokens={}",
                        ctx.sessionId(), f.turns(), f.usage().total());
            } else if (event instanceof AgentEvent.Failed f) {
                log.warn("[session={}] Failed reason={}",
                        ctx.sessionId(), f.reason(), f.cause());
            } else if (event instanceof AgentEvent.Cancelled) {
                log.info("[session={}] Cancelled", ctx.sessionId());
            } else {
                /* token deltas etc. not logged at INFO to avoid noise */
            }
        } catch (Throwable t) {
            log.warn("Logging listener failed", t);
        }
    }
}

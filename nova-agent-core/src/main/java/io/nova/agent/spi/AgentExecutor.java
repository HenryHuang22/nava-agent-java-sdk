package io.nova.agent.spi;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import reactor.core.publisher.Flux;

public interface AgentExecutor {
    Flux<AgentEvent> execute(AgentRequest req);
}

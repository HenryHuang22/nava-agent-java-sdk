package io.nova.examples;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.AgentService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/agent")
public class ChatController {

    private final AgentService agent;

    public ChatController(AgentService agent) {
        this.agent = agent;
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<AgentEvent> chat(@RequestBody Map<String, String> body) {
        String sid = body.getOrDefault("sessionId", UUID.randomUUID().toString());
        return agent.streamChat(sid, body.get("prompt"));
    }
}

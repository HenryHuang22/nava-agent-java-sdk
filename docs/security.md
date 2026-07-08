# Security: implementing `SkillGuard`

Nova Agent does not assume a particular auth model. Instead it exposes a single, small SPI —
`io.nova.agent.spi.SkillGuard` — that you implement to (a) decide which skills the LLM is allowed to
*see* for a given user, and (b) authorise each invocation right before it runs. This document shows a
full role-based example that reads `userId`/`roles` from `AgentContext.attributes`, hides admin
skills, enforces resource ownership, and explains how the `AgentContext` gets populated in the first
place.

## The SPI

```java
package io.nova.agent.spi;

import io.nova.agent.event.AgentContext;
import io.nova.agent.skill.SkillDeniedException;
import io.nova.agent.skill.SkillDescriptor;

public interface SkillGuard {
    Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all);
    void checkInvoke(SkillDescriptor skill, Map<String, Object> args, AgentContext ctx)
            throws SkillDeniedException;
}
```

- **`visibleSkills`** filters the tool list that the LLM sees in this turn. The executor calls it on
  every turn before talking to the model, so changes take effect immediately.
- **`checkInvoke`** runs immediately before each skill call. Throw `SkillDeniedException` to deny; the
  executor converts the denial into a `denied` tool observation (which goes back to the model) and
  records the call with metric tag `outcome=denied`.

`AgentContext` is a `(sessionId, attributes)` record:

```java
public record AgentContext(String sessionId, Map<String, Object> attributes) {
    public <T> T attribute(String key);   // convenience getter
}
```

## The flow

```
HTTP request ──► your controller
                  │
                  │ populate AgentContext.attributes from SecurityContextHolder
                  ▼
              agent.streamChat(AgentRequest)
                  │
                  ▼
            SpringAiAgentExecutor.runLoop
                  │
                  ├── guard.visibleSkills(ctx, all)   ◄── per-turn tool list
                  │
                  └── for each requested tool call:
                        guard.checkInvoke(skill, args, ctx)
                          │ throw SkillDeniedException ─► "denied" observation + metric
                          │ otherwise                  ─► skill runs
```

Two consequences fall out of this design:

1. **`visibleSkills` is the coarse filter; `checkInvoke` is the fine one.** Hiding a skill in
   `visibleSkills` means the model never even hears about it. `checkInvoke` is your second line of
   defence — never assume the model can't ask for a skill it can't see (prompt injection, future
   skill list changes, etc.).
2. **Always authorise in `checkInvoke`, even for visible skills.** Visibility is a UX/efficiency
   concern; `checkInvoke` is the security boundary.

## Populating `AgentContext` from `SecurityContextHolder`

Spring Security puts the authenticated principal in a thread-local `SecurityContextHolder`. You
read it in your controller and push the values into the `AgentRequest` via its builder:

```java
import io.nova.agent.event.AgentRequest;
import io.nova.agent.service.AgentService;
import io.nova.agent.event.AgentEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/agent")
public class ChatController {

    private final AgentService agent;

    public ChatController(AgentService agent) { this.agent = agent; }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<AgentEvent> chat(@RequestBody ChatRequest body) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var principal = (AuthenticatedUser) auth.getPrincipal();   // your custom principal

        AgentRequest req = AgentRequest.builder()
                .sessionId(body.sessionId())
                .prompt(body.prompt())
                .attribute("userId", principal.id())
                .attribute("roles", principal.roles())              // Set<String>
                .attribute("tenantId", principal.tenantId())
                .build();

        return agent.streamChat(req);
    }

    public record ChatRequest(String sessionId, String prompt) {}
}
```

`AgentRequest.Builder.attribute(k, v)` mutates a map that becomes `AgentContext.attributes`. The
context is then threaded through the entire loop and handed back to your `SkillGuard` on every
`visibleSkills`/`checkInvoke` call.

> **Streaming + security context.** `streamChat` returns a `Flux` that may be evaluated after the
> HTTP request thread has returned. Because you captured the principal eagerly in the controller and
> stuffed it into `AgentContext`, the guard does not need `SecurityContextHolder` at all — the values
> travel with the request. Don't read `SecurityContextHolder` from inside the guard.

## An RBAC `SkillGuard`

The example below:

- Hides any skill tagged `"admin"` from users who don't have the `ROLE_ADMIN` role.
- In `checkInvoke`, re-checks the admin tag (defence in depth) and enforces per-resource ownership
  for skills tagged `"own-order"`.

```java
import io.nova.agent.event.AgentContext;
import io.nova.agent.skill.SkillDeniedException;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.spi.SkillGuard;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

public class RoleBasedSkillGuard implements SkillGuard {

    private final OrderOwnershipService ownership;   // your service

    public RoleBasedSkillGuard(OrderOwnershipService ownership) {
        this.ownership = ownership;
    }

    @Override
    public Collection<SkillDescriptor> visibleSkills(AgentContext ctx,
                                                     Collection<SkillDescriptor> all) {
        Set<String> roles = ctx.attribute("roles");   // Set<String>
        boolean isAdmin = roles != null && roles.contains("ROLE_ADMIN");

        return all.stream()
                .filter(skill -> isAdmin || !skill.tags().contains("admin"))
                .collect(Collectors.toList());
    }

    @Override
    public void checkInvoke(SkillDescriptor skill, java.util.Map<String, Object> args,
                            AgentContext ctx) throws SkillDeniedException {
        String userId = ctx.attribute("userId");
        Set<String> roles = ctx.attribute("roles");
        boolean isAdmin = roles != null && roles.contains("ROLE_ADMIN");

        // Defence in depth: even if the model somehow asks for an admin skill, deny it.
        if (skill.tags().contains("admin") && !isAdmin) {
            throw new SkillDeniedException("User " + userId + " may not call admin skill "
                    + skill.name());
        }

        // Per-resource ownership for skills that touch a specific order.
        if (skill.tags().contains("own-order")) {
            String orderId = String.valueOf(args.get("orderId"));
            String tenantId = ctx.attribute("tenantId");
            if (!ownership.owns(userId, tenantId, orderId)) {
                throw new SkillDeniedException("Order " + orderId + " does not belong to "
                        + userId);
            }
        }
    }
}
```

Tag skills accordingly:

```java
@AgentSkill(description = "Delete any order", tags = {"admin", "mutation"})
public String deleteOrder(@Param(description = "order id") String orderId) { ... }

@AgentSkill(description = "Refund an order by id",
            tags = {"billing", "mutation", "own-order"})
public String refund(@Param(description = "order id") String orderId) { ... }
```

Wire the guard in (the bean name `novaSkillGuard` matches the auto-config, so yours wins):

```java
@Configuration
public class SecurityConfig {

    @Bean
    public SkillGuard novaSkillGuard(OrderOwnershipService ownership) {
        return new RoleBasedSkillGuard(ownership);
    }
}
```

## What denial looks like to the model

When `checkInvoke` throws `SkillDeniedException`, the executor:

1. Records a `denied` observation for the tool call (rendered as
   `"Tool <name> was denied: <message>"`).
2. Adds it to the session as a tool result.
3. Emits a `ToolCallEnd` event with `error instanceof SkillDeniedException`.
4. The metrics listener tags the `nova.agent.tool.call` timer with `outcome=denied`.

The LLM then sees the denial and can apologise to the user or ask for a different resource. This is
intentional — denials are part of the conversation, not a silent failure.

For skills where a denial should be invisible to the model (e.g. you don't want the model to learn
that a hidden skill exists), hide the skill entirely in `visibleSkills` instead.

## Checklist

- Capture auth identity eagerly in the controller, push it into `AgentRequest.attributes` — never
  read `SecurityContextHolder` from the executor or guard.
- Implement `visibleSkills` for coarse filtering, but **always** re-check in `checkInvoke`.
- Tag destructive skills with `ErrorPolicy.FAIL_FAST` so a denial aborts the turn rather than letting
  the model retry until it finds a vulnerable argument.
- Add tenant scoping to ownership checks (`userId` + `tenantId`) so a leaked id from one tenant
  can't be replayed against another.

## Next

- [Extending Nova: SPIs](extending.md)
- [Observability: metrics & tracing](observability.md)

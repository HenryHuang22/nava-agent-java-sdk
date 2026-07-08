package io.nova.examples;

import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.AgentSkillGroup;
import io.nova.agent.annotation.Param;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@AgentSkillGroup(description = "Customer order refund operations")
public class RefundSkills {

    private final Map<String, String> db = new java.util.concurrent.ConcurrentHashMap<>(Map.of(
            "ORD-1", "shipped", "ORD-2", "delivered", "ORD-3", "refunded"));

    @AgentSkill(description = "Query the status of an order by id")
    public String queryOrder(@Param(description = "order id") String orderId) {
        return db.getOrDefault(orderId, "not-found");
    }

    @AgentSkill(description = "List all known order ids")
    public List<String> listOrders() {
        return List.copyOf(db.keySet());
    }

    @AgentSkill(description = "Refund an order if it has not already been refunded")
    public String refund(@Param(description = "order id") String orderId) {
        String status = db.getOrDefault(orderId, "not-found");
        if ("refunded".equals(status)) {
            throw new IllegalStateException("Order " + orderId + " is already refunded");
        }
        db.put(orderId, "refunded");
        return "refunded:" + orderId;
    }
}

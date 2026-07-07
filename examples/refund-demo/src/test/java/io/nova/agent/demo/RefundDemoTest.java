package io.nova.agent.demo;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RefundDemoTest {
    @Test
    void moduleNameReturnsDemo() {
        assertEquals("refund-demo", RefundDemo.moduleName());
    }
}

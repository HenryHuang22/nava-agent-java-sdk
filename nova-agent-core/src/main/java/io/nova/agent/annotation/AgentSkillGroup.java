package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AgentSkillGroup {
    String value() default "";
    String description() default "";
    boolean enabled() default true;
}

package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AgentSkill {
    String name() default "";
    String description();
    String[] examples() default {};
    ErrorPolicy onError() default ErrorPolicy.RETURN_TO_MODEL;
    String[] tags() default {};
    long timeoutMs() default 0;
}

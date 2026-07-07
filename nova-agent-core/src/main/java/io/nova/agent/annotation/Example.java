package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(Examples.class)
@Documented
public @interface Example {
    String input();
    String output();
    String note() default "";
}

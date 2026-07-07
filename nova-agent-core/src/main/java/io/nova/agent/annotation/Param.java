package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Param {
    String name() default "";
    String description() default "";
    boolean required() default true;
    String example() default "";
}

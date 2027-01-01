package com.engineeringwithspringboot.showcase.topk.desks;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;

/** There only with {@code DEMO=true}. Without it nobody lends, and there are no buttons. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnBooleanProperty("desks.demo")
public @interface OnlyInTheDemo {
}

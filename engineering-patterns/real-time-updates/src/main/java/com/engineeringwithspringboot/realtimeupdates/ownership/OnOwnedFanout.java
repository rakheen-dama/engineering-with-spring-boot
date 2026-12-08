package com.engineeringwithspringboot.realtimeupdates.ownership;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/** Active when {@code realtime.fanout} is {@code modulo} or {@code ring}: one instance owns each room. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnExpression("'${realtime.fanout:in-process}' == 'modulo' or '${realtime.fanout:in-process}' == 'ring'")
@interface OnOwnedFanout {
}

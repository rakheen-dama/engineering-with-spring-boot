package com.engineeringwithspringboot.showcase.uber.ride.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The person a request is made for ({@link Callers}): a {@code Person}, who must be known, or a {@code String}, the id of
 * somebody who may not be.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Caller {

    enum Who { ANYBODY, RIDER, DRIVER }

    /** Everybody else is turned down before the rest of the request is looked at. */
    Who value() default Who.ANYBODY;
}

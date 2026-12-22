package com.engineeringwithspringboot.showcase.strava.activity.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Who a request is made for ({@link Callers}): an {@code Athlete}, whom we know, or a {@code String}, the id of somebody who
 * may still be unknown.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Caller {

    /** The request writes under {@code athleteId} in its path, so the caller must be that athlete. */
    boolean writes() default false;
}

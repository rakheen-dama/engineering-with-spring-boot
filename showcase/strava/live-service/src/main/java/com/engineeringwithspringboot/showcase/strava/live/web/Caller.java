package com.engineeringwithspringboot.showcase.strava.live.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The athlete a request is made for ({@link Callers}). {@code themself}: the path must be theirs, else 403 {@code not-yours}. */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Caller {

    boolean themself() default false;
}

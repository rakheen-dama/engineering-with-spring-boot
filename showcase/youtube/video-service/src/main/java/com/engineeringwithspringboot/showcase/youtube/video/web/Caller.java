package com.engineeringwithspringboot.showcase.youtube.video.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The person a request is made for ({@link Callers}). {@code maker}: a learner is refused. */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Caller {

    boolean maker() default false;
}

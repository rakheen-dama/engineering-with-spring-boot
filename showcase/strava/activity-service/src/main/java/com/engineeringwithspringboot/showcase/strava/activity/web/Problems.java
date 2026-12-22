package com.engineeringwithspringboot.showcase.strava.activity.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The errors an operation may answer, for the API docs ({@link ApiDocs}); those that any operation may, left out. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Problems {

    int[] value();
}

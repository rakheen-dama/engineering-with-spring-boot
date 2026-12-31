package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The errors an operation may answer, for the API docs ({@link ApiDocs}). */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface MayAnswer {

    Code[] value();
}

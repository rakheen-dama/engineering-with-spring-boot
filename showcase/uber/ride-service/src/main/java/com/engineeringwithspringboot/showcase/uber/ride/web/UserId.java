package com.engineeringwithspringboot.showcase.uber.ride.web;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A person's id. It becomes part of keys in Redis, so it is checked before anything else. */
@Pattern(regexp = UserId.FORM)
@ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({ElementType.PARAMETER, ElementType.FIELD, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
public @interface UserId {

    String FORM = "[a-z][a-z0-9-]{1,31}";

    String message() default "must be a person's id";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

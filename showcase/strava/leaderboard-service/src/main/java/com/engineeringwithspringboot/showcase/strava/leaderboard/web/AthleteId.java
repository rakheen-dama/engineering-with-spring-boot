package com.engineeringwithspringboot.showcase.strava.leaderboard.web;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** An athlete's id. It becomes part of keys in Redis, so it is checked before anything else. */
@Pattern(regexp = AthleteId.FORM)
@ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({ElementType.PARAMETER, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface AthleteId {

    String FORM = "[a-z][a-z0-9-]{1,31}";

    String message() default "must be an athlete's id";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

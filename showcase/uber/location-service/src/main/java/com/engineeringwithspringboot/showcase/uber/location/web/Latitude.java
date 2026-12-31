package com.engineeringwithspringboot.showcase.uber.location.web;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The latitudes that Redis can index. */
@DecimalMin("-85.05112878")
@DecimalMax("85.05112878")
@ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({ElementType.PARAMETER, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Latitude {

    String message() default "must be a latitude from -85.05112878 to 85.05112878";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

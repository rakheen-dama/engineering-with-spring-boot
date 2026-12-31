package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** How many titles of a list somebody wants. */
@Min(1)
@Max(Limit.ALL)
@ReportAsSingleViolation
@Constraint(validatedBy = {})
@Parameter(description = "the first so many titles, 1 to 1000")
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@interface Limit {

    int ALL = 1_000;
    String USUAL = "100";

    String message() default "must be a whole number from 1 to 1000";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

package com.engineeringwithspringboot.contention.web;

import com.engineeringwithspringboot.contention.NotFoundException;
import com.engineeringwithspringboot.contention.UnknownStrategyException;
import com.engineeringwithspringboot.contention.support.RetriesExhaustedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail notFound(NotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler({UnknownStrategyException.class, IllegalArgumentException.class})
    public ProblemDetail badRequest(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    /** Optimistic / serializable strategies that lost too many races in a row. Worth counting in k6. */
    @ExceptionHandler(RetriesExhaustedException.class)
    public ProblemDetail retriesExhausted(RetriesExhaustedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }
}

package com.engineeringwithspringboot.temporal.web;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiExceptionHandler {

    @ExceptionHandler(UnknownStrategyException.class)
    ProblemDetail unknownStrategy(UnknownStrategyException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /** Temporal's own NOT_FOUND (no such workflow id) becomes a 404; anything else stays a 500. */
    @ExceptionHandler(StatusRuntimeException.class)
    ResponseEntity<ProblemDetail> temporal(StatusRuntimeException ex) {
        if (ex.getStatus().getCode() != Status.Code.NOT_FOUND) throw ex;
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getStatus().getDescription()));
    }
}

package com.engineeringwithspringboot.elasticsearch.web;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(UnknownStrategyException.class)
    ProblemDetail unknownStrategy(UnknownStrategyException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /** Pass Elasticsearch's own refusal through, e.g. "Result window is too large" or a version conflict. */
    @ExceptionHandler(ElasticsearchException.class)
    ProblemDetail elasticsearch(ElasticsearchException ex) {
        var status = HttpStatus.resolve(ex.status());
        return ProblemDetail.forStatusAndDetail(status == null ? HttpStatus.BAD_GATEWAY : status, ex.getMessage());
    }
}

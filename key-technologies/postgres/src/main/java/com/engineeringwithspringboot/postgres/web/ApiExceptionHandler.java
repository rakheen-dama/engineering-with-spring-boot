package com.engineeringwithspringboot.postgres.web;

import com.engineeringwithspringboot.postgres.db.SqlStates;
import java.sql.SQLException;
import org.springframework.dao.DataAccessException;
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

    /** Pass Postgres's own refusal through, with its SQLSTATE (e.g. 23503 foreign key, 53300 too many connections). */
    @ExceptionHandler(DataAccessException.class)
    ProblemDetail postgres(DataAccessException ex) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMostSpecificCause().getMessage());
        problem.setProperty("sqlState", SqlStates.of(ex));
        return problem;
    }

    /** The same, for plain JDBC that Spring never translated, e.g. episode 7's refused DriverManager connection (53300). */
    @ExceptionHandler(SQLException.class)
    ProblemDetail jdbc(SQLException ex) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setProperty("sqlState", SqlStates.of(ex));
        return problem;
    }
}

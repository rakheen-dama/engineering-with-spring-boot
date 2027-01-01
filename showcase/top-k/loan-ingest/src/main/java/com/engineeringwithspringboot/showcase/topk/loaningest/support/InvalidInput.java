package com.engineeringwithspringboot.showcase.topk.loaningest.support;

import java.util.List;

/** Input that isn't right: a 400 that names the fields and what was expected, never what was sent. */
public class InvalidInput extends RuntimeException {

    /** Where it is, such as {@code loans[3].titleId}, and what is wrong with it. */
    public record Problem(String field, String message) {
    }

    private final List<Problem> problems;

    public InvalidInput(List<Problem> problems) {
        super("not as the API describes it", null, false, false);
        this.problems = List.copyOf(problems);
    }

    public List<Problem> problems() {
        return problems;
    }
}

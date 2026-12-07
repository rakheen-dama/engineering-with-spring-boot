package com.engineeringwithspringboot.longrunningtasks.export;

/**
 * One way to handle "export my account". Each implementation is a Spring bean named by its URL
 * key, selected with {@code POST /exports?strategy=<key>}.
 */
public interface ExportStrategy {

    /**
     * @param idempotencyKey the client's key for this action, or {@code null}. Only strategies
     *                       from episode 5 on use it.
     */
    Submission submit(ExportRequest request, String idempotencyKey);
}

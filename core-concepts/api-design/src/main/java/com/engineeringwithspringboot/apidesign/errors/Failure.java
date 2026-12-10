package com.engineeringwithspringboot.apidesign.errors;

import java.util.Map;
import org.springframework.http.HttpStatusCode;

/**
 * Something went wrong, described once, before an {@link ErrorStyle} turns it into a response.
 *
 * @param framework true when Spring raised it (unknown route, bad JSON...), false when our code did
 * @param extra     more machine-readable detail, e.g. the fields that failed validation
 */
public record Failure(HttpStatusCode status, String code, String detail, Throwable cause, boolean framework,
                      Map<String, Object> extra) {
}

package com.engineeringwithspringboot.showcase.topk.gateway.support;

import jakarta.servlet.ServletRequest;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;

/** The route a request took. Its id is {@code <service>:<what>}, so the id says who is behind it. */
public final class Route {

    /** Where desks hand in. */
    public static final String LOANS = "/v1/loans";

    private Route() {
    }

    /** Null if the request took none. */
    public static String id(ServletRequest request) {
        var id = request.getAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR);
        return id == null ? null : id.toString();
    }

    /** The service behind it, or null. */
    public static String service(ServletRequest request) {
        var id = id(request);
        return id == null ? null : id.split(":", 2)[0];
    }
}

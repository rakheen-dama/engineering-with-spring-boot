package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BodyFilterFunctions.modifyResponseBody;

import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.databind.node.ObjectNode;

/**
 * A service's OpenAPI document as it is true at the edge: without paths that the gateway doesn't route (the counting room's,
 * if it is closed), and with this address in place of the service's own.
 */
final class ServiceDocs {

    private final Set<String> routed;
    private final BiFunction<ServerRequest, ServerResponse, ServerResponse> atTheEdge =
            modifyResponseBody(ObjectNode.class, ObjectNode.class, null, (request, response, docs) -> atTheEdge(docs));

    ServiceDocs(Set<String> routed) {
        this.routed = routed.stream().map(ServiceDocs::shape).collect(Collectors.toUnmodifiableSet());
    }

    ServerResponse rewrite(ServerRequest request, ServerResponse response) {
        if (!response.statusCode().is2xxSuccessful()) {
            return response;
        }
        if (!MediaType.APPLICATION_JSON.equalsTypeAndSubtype(response.headers().getContentType())) {
            throw new IllegalStateException("not an OpenAPI document");
        }
        return atTheEdge.apply(request, response);
    }

    private ObjectNode atTheEdge(ObjectNode docs) {
        if (docs.get("paths") instanceof ObjectNode paths) {
            paths.propertyNames().stream().filter(path -> !routed.contains(shape(path))).toList().forEach(paths::remove);
        }
        docs.putArray("servers").addObject().put("url", "/");
        return docs;
    }

    /** Whatever a service calls its variables. */
    private static String shape(String path) {
        return path.replaceAll("\\{[^}]*}", "{}");
    }
}

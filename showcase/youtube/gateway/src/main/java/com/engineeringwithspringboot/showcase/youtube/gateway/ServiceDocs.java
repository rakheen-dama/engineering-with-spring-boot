package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BodyFilterFunctions.modifyResponseBody;

import java.util.function.BiFunction;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.databind.node.ObjectNode;

/**
 * A service's OpenAPI document as it is true at the edge: without the paths only other services may call, which the
 * gateway doesn't route, and with this address in place of the service's own.
 */
final class ServiceDocs {

    private static final BiFunction<ServerRequest, ServerResponse, ServerResponse> REWRITE =
            modifyResponseBody(ObjectNode.class, ObjectNode.class, null, (request, response, docs) -> atTheEdge(docs));

    private ServiceDocs() {
    }

    static ServerResponse atTheEdge(ServerRequest request, ServerResponse response) {
        if (!response.statusCode().is2xxSuccessful()) {
            return response;
        }
        if (!MediaType.APPLICATION_JSON.equalsTypeAndSubtype(response.headers().getContentType())) {
            throw new IllegalStateException("not an OpenAPI document");
        }
        return REWRITE.apply(request, response);
    }

    private static ObjectNode atTheEdge(ObjectNode docs) {
        if (docs.get("paths") instanceof ObjectNode paths) {
            paths.propertyNames().stream().filter(path -> !path.startsWith("/api/"))
                    .toList().forEach(paths::remove);
        }
        docs.putArray("servers").addObject().put("url", "/");
        return docs;
    }
}

package com.engineeringwithspringboot.showcase.uber.gateway;

import java.util.LinkedHashSet;
import org.springdoc.core.properties.AbstractSwaggerUiConfigProperties.SwaggerUrl;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Swagger UI's list: the docs of every service that is routed, so the city's only with the demo on, and the gateway's own. */
@Component
class DocsList {

    /** @param swagger not there if Swagger UI is switched off */
    DocsList(GatewayProperties properties, ObjectProvider<SwaggerUiConfigProperties> swagger) {
        var urls = new LinkedHashSet<SwaggerUrl>();
        properties.services().keySet().forEach(service -> urls.add(docs(service)));
        urls.add(docs("gateway"));
        swagger.ifAvailable(ui -> ui.setUrls(urls));
    }

    private static SwaggerUrl docs(String name) {
        return new SwaggerUrl(name, "/api/docs/" + name, name);
    }
}

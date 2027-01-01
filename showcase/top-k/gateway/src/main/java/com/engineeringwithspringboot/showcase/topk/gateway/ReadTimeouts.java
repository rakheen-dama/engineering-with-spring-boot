package com.engineeringwithspringboot.showcase.topk.gateway;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Route;
import java.io.IOException;
import java.time.Duration;
import org.apache.hc.client5.http.classic.ExecChain;
import org.apache.hc.client5.http.classic.ExecChainHandler;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * How long each service may keep silent ({@code gateway.services.*.read-timeout}). Spring Boot's setting is one for all, and
 * the board has to give up long before a desk does.
 */
@Component
class ReadTimeouts implements ExecChainHandler {

    private final GatewayProperties properties;

    ReadTimeouts(GatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    public ClassicHttpResponse execute(ClassicHttpRequest request, ExecChain.Scope scope, ExecChain chain)
            throws IOException, HttpException {
        var most = current();
        if (most != null) {
            scope.clientContext.setRequestConfig(RequestConfig.copy(scope.clientContext.getRequestConfigOrDefault())
                    .setResponseTimeout(Timeout.of(most)).build());
        }
        return chain.proceed(request, scope);
    }

    private Duration current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current) {
            var service = properties.services().get(Route.service(current.getRequest()));
            return service == null ? null : service.readTimeout();
        }
        return null;
    }
}

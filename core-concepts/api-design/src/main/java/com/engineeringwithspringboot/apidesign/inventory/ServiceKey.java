package com.engineeringwithspringboot.apidesign.inventory;

import com.engineeringwithspringboot.apidesign.security.ApiKeys;
import com.engineeringwithspringboot.apidesign.security.Caller;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

/** gRPC's equivalent of the HTTP filter chain: no {@code x-api-key} of one of our services, no call. */
@Component
@GlobalServerInterceptor
class ServiceKey implements ServerInterceptor {

    static final Metadata.Key<String> API_KEY = Metadata.Key.of("x-api-key", Metadata.ASCII_STRING_MARSHALLER);

    private final ApiKeys keys;

    ServiceKey(ApiKeys keys) {
        this.keys = keys;
    }

    @Override
    public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                                                       ServerCallHandler<Q, R> next) {
        var key = headers.get(API_KEY);
        boolean service = key != null && keys.find(key).map(c -> c.is(Caller.SERVICE)).orElse(false);
        if (!service) {
            call.close(Status.UNAUTHENTICATED.withDescription("an inventory API key is required"), new Metadata());
            return new ServerCall.Listener<>() {
            };
        }
        return next.startCall(call, headers);
    }
}

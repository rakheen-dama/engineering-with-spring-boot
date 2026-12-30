package com.engineeringwithspringboot.jobscheduler.worker.effects;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerHooks;
import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** Calls the system a task is about, with the time that task may take. Any answer but a 2xx is a failure. */
@Component
class Outside {

    private final Map<String, RestClient> clients;
    private final WorkerHooks hooks;

    Outside(WorkerProperties properties, RestClient.Builder builder, WorkerHooks hooks) {
        this.hooks = hooks;
        var connections = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout()).build();
        this.clients = properties.timeouts().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, task -> {
            var requests = new JdkClientHttpRequestFactory(connections);
            requests.setReadTimeout(task.getValue());
            return builder.clone().requestFactory(requests)
                    .baseUrl(properties.outside() + "/tasks/" + task.getKey()).build();
        }));
    }

    /** {@code key}: null to send none. */
    void call(RunMessage run, int attempt, String key) {
        hooks.beforeCall(run, attempt);
        try {
            post(run, key);
        } catch (ResourceAccessException e) {              // its message has the address in it, which is nobody's business
            throw new TaskFailed(run.task() + (tookTooLong(e) ? " took too long to answer" : " could not be reached"), e);
        }
        hooks.afterCall(run, attempt);
    }

    private void post(RunMessage run, String key) {
        clients.get(run.task()).post().contentType(MediaType.APPLICATION_JSON)
                .headers(h -> {
                    if (key != null) {
                        h.set("Idempotency-Key", key);
                    }
                })
                .body(Map.of("userId", run.userId(), "due", run.due(), "parameters", run.parameters()))
                .retrieve().onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
                    throw new TaskFailed(run.task() + " answered " + response.getStatusCode().value());
                }).toBodilessEntity();
    }

    /** Connected, but no answer in time. */
    private static boolean tookTooLong(Throwable e) {
        for (var cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException) {
                return !(cause instanceof HttpConnectTimeoutException);
            }
        }
        return false;
    }
}

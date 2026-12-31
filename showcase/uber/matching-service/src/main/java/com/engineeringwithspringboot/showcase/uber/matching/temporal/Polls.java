package com.engineeringwithspringboot.showcase.uber.matching.temporal;

import com.engineeringwithspringboot.showcase.uber.matching.support.OutageLog;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall.SimpleForwardingClientCall;
import io.grpc.ForwardingClientCallListener.SimpleForwardingClientCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.temporal.api.workflowservice.v1.PollActivityTaskQueueResponse;
import io.temporal.api.workflowservice.v1.PollWorkflowTaskQueueResponse;
import io.temporal.api.workflowservice.v1.WorkflowServiceGrpc;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * How the workers ask Temporal for work. Temporal's SDK doubles its pause after every question that failed, up to a minute, and
 * nothing ends such a pause: after an outage nobody would be matched for most of a rider's minute. So a question that failed is
 * answered here, a second later, with what Temporal says when it has nothing to do, and the SDK asks again at once.
 */
@Component
class Polls implements ClientInterceptor {

    private static final long PAUSE = 1;                             // s

    /** The questions for one kind of work, workflows or activities. */
    private static final class Kind {

        private final MethodDescriptor<?, ?> method;
        private final Object nothingToDo;
        private final AtomicInteger waiting = new AtomicInteger();
        private volatile boolean answered;

        private Kind(MethodDescriptor<?, ?> method, Object nothingToDo) {
            this.method = method;
            this.nothingToDo = nothingToDo;
        }

        /** Somebody waits for an answer now, or the last one was good: then all of them are at work. */
        private boolean asking() {
            return waiting.get() > 0 || answered;
        }
    }

    /** Temporal's: shared with {@link TemporalLink}, so that an outage is one line whoever notices it first. */
    final OutageLog outages = new OutageLog(LoggerFactory.getLogger(Polls.class), "Temporal");
    private final Kind workflows = new Kind(WorkflowServiceGrpc.getPollWorkflowTaskQueueMethod(), PollWorkflowTaskQueueResponse.getDefaultInstance());
    private final Kind activities = new Kind(WorkflowServiceGrpc.getPollActivityTaskQueueMethod(), PollActivityTaskQueueResponse.getDefaultInstance());

    /** Whether work of both kinds would be taken. */
    boolean asking() {
        return workflows.asking() && activities.asking();
    }

    /** How many questions wait for an answer. */
    int waiting() {
        return workflows.waiting.get() + activities.waiting.get();
    }

    @Override
    public <Q, A> ClientCall<Q, A> interceptCall(MethodDescriptor<Q, A> method, CallOptions options, Channel next) {
        var call = next.newCall(method, options);
        for (var kind : new Kind[] {workflows, activities}) {
            if (kind.method.getFullMethodName().equals(method.getFullMethodName())) {
                @SuppressWarnings("unchecked") var nothingToDo = (A) kind.nothingToDo;
                return new Poll<>(call, kind, nothingToDo, options.getExecutor(), outages);
            }
        }
        return call;
    }

    private static final class Poll<Q, A> extends SimpleForwardingClientCall<Q, A> {

        private final Kind kind;
        private final A nothingToDo;
        private final Executor caller;                               // who waits for the answer looks for it here
        private final OutageLog outages;
        private final AtomicBoolean over = new AtomicBoolean();
        private volatile boolean cancelled;
        private volatile Listener<A> pausing;

        private Poll(ClientCall<Q, A> call, Kind kind, A nothingToDo, Executor caller, OutageLog outages) {
            super(call);
            this.kind = kind;
            this.nothingToDo = nothingToDo;
            this.caller = caller == null ? Runnable::run : caller;
            this.outages = outages;
        }

        @Override
        public void start(Listener<A> listener, Metadata headers) {
            kind.waiting.incrementAndGet();
            super.start(new SimpleForwardingClientCallListener<>(listener) {
                @Override
                public void onClose(Status status, Metadata trailers) {
                    kind.waiting.decrementAndGet();
                    if (status.isOk()) {
                        kind.answered = true;
                        super.onClose(status, trailers);
                    } else if (cancelled) {
                        super.onClose(status, trailers);
                    } else {
                        kind.answered = false;
                        outages.failed(status.asRuntimeException());
                        pause(listener);
                    }
                }
            }, headers);
        }

        private void pause(Listener<A> listener) {
            pausing = listener;
            if (cancelled) {
                end();
                return;
            }
            CompletableFuture.delayedExecutor(PAUSE, TimeUnit.SECONDS, caller).execute(() -> {
                if (over.compareAndSet(false, true)) {
                    listener.onMessage(nothingToDo);
                    listener.onClose(Status.OK, new Metadata());
                }
            });
        }

        /** The worker stops: it waits for the end of its question, also of one that has ended here already. */
        @Override
        public void cancel(String message, Throwable cause) {
            cancelled = true;
            super.cancel(message, cause);
            if (pausing != null) {
                end();
            }
        }

        private void end() {
            if (over.compareAndSet(false, true)) {
                caller.execute(() -> pausing.onClose(Status.CANCELLED, new Metadata()));
            }
        }
    }
}

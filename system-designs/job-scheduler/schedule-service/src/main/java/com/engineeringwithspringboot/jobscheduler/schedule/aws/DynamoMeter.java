package com.engineeringwithspringboot.jobscheduler.schedule.aws;

import com.engineeringwithspringboot.jobscheduler.schedule.Schema;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkRequest;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttribute;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.services.dynamodb.model.*;

/**
 * Asks DynamoDB what every request costs ({@code ReturnConsumedCapacity}) and adds it up per operation and table: the
 * contracts and the measurements count requests, items and capacity units, not time. For {@code runs} it also adds up
 * the write units each partition key got (episode 7). Each request is a span in the trace.
 */
@Component
public class DynamoMeter implements ExecutionInterceptor {

    /** {@code units}: read or write units, depending on the operation, indexes included; {@code items}: items read. */
    public record Cost(long requests, double units, long items) {

        Cost plus(Cost other) {
            return new Cost(requests + other.requests, units + other.units, items + other.items);
        }
    }

    private static final ExecutionAttribute<Observation> SPAN = new ExecutionAttribute<>(DynamoMeter.class.getName());

    private final Map<String, Cost> costs = new ConcurrentHashMap<>();
    private final Map<String, Double> writesByKey = new ConcurrentHashMap<>();
    private final ObservationRegistry observations;

    DynamoMeter(ObservationRegistry observations) {
        this.observations = observations;
    }

    /** Costs since the start, by "Operation table". */
    public Map<String, Cost> costs() {
        return new TreeMap<>(costs);
    }

    /** The cost so far of every operation on a table whose name starts with {@code prefix}. */
    public Cost cost(String prefix) {
        return costs.entrySet().stream().filter(e -> e.getKey().startsWith(prefix)).map(Map.Entry::getValue)
                .reduce(new Cost(0, 0, 0), Cost::plus);
    }

    /** Write units so far on {@code runs} itself, without its index, by partition key. */
    public Map<String, Double> runWritesByPartitionKey() {
        return new TreeMap<>(writesByKey);
    }

    @Override
    public SdkRequest modifyRequest(Context.ModifyRequest context, ExecutionAttributes attributes) {
        var each = ReturnConsumedCapacity.INDEXES;
        return switch (context.request()) {
            case GetItemRequest r -> r.toBuilder().returnConsumedCapacity(each).build();
            case BatchGetItemRequest r -> r.toBuilder().returnConsumedCapacity(each).build();
            case QueryRequest r -> r.toBuilder().returnConsumedCapacity(each).build();
            case ScanRequest r -> r.toBuilder().returnConsumedCapacity(each).build();
            case PutItemRequest r -> r.toBuilder().returnConsumedCapacity(each).build();
            case UpdateItemRequest r -> r.toBuilder().returnConsumedCapacity(each).build();
            case TransactWriteItemsRequest r -> r.toBuilder().returnConsumedCapacity(each).build();
            case SdkRequest other -> other;
        };
    }

    @Override
    public void beforeExecution(Context.BeforeExecution context, ExecutionAttributes attributes) {
        var operation = context.request().getClass().getSimpleName().replace("Request", "");
        attributes.putAttribute(SPAN, Observation.start("dynamodb " + operation, observations));
    }

    @Override
    public void afterExecution(Context.AfterExecution context, ExecutionAttributes attributes) {
        attributes.getAttribute(SPAN).stop();
        switch (context.response()) {
            case GetItemResponse r -> add("GetItem", List.of(r.consumedCapacity()), 1);
            case BatchGetItemResponse r -> add("BatchGetItem", r.consumedCapacity(),
                    r.responses().values().stream().mapToInt(List::size).sum());
            case QueryResponse r -> add("Query", List.of(r.consumedCapacity()), r.scannedCount());
            case ScanResponse r -> add("Scan", List.of(r.consumedCapacity()), r.scannedCount());
            case PutItemResponse r -> {
                add("PutItem", List.of(r.consumedCapacity()), 0);
                written(((PutItemRequest) context.request()).item(), r.consumedCapacity());
            }
            case UpdateItemResponse r -> {
                add("UpdateItem", List.of(r.consumedCapacity()), 0);
                written(((UpdateItemRequest) context.request()).key(), r.consumedCapacity());
            }
            case TransactWriteItemsResponse r -> {
                add("TransactWriteItems", r.consumedCapacity(), 0);
                r.consumedCapacity().stream().filter(c -> c.tableName().equals(Schema.RUNS)).forEach(c ->
                        ((TransactWriteItemsRequest) context.request()).transactItems().stream()
                                .filter(i -> i.put() != null && i.put().tableName().equals(Schema.RUNS))
                                .forEach(i -> written(i.put().item(), c)));
            }
            default -> { }
        }
    }

    @Override
    public void onExecutionFailure(Context.FailedExecution context, ExecutionAttributes attributes) {
        var span = attributes.getAttribute(SPAN);
        if (span != null) {
            span.error(context.exception());
            span.stop();
        }
    }

    private void written(Map<String, AttributeValue> item, ConsumedCapacity capacity) {
        if (capacity.tableName().equals(Schema.RUNS)) {
            writesByKey.merge(item.get("due_hour").s(), capacity.table().capacityUnits(), Double::sum);
        }
    }

    private void add(String operation, List<ConsumedCapacity> capacities, int items) {
        for (var capacity : capacities) {
            costs.merge(operation + " " + capacity.tableName(), new Cost(1, capacity.capacityUnits(), items), Cost::plus);
        }
    }
}

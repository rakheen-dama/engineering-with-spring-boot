package com.engineeringwithspringboot.vectordatabases.qdrant;

import static io.qdrant.client.ConditionFactory.match;
import static io.qdrant.client.PointIdFactory.id;
import static io.qdrant.client.ValueFactory.value;
import static io.qdrant.client.VectorsFactory.vectors;

import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.QueryFactory;
import io.qdrant.client.grpc.Collections.CollectionInfo;
import io.qdrant.client.grpc.Collections.CollectionStatus;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.PayloadSchemaType;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.qdrant.client.grpc.Common.Filter;
import io.qdrant.client.grpc.Points.PointStruct;
import io.qdrant.client.grpc.Points.QueryPoints;
import io.qdrant.client.grpc.Points.SearchParams;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 10: the same 100,000 points in Qdrant. A point is an id, a vector and a JSON payload ({@code seller},
 * {@code cluster}); a collection is Qdrant's table. Qdrant's own source of truth here is Postgres: the points are
 * copied from the {@code points} table, as a vector database is fed from the system of record.
 */
@Component
public class QdrantPoints {

    private static final Logger log = LoggerFactory.getLogger(QdrantPoints.class);
    private static final int BATCH = 1_000;
    private static final Duration INDEXING_TIMEOUT = Duration.ofMinutes(3);

    private final QdrantClient qdrant;
    private final JdbcClient jdbc;

    public QdrantPoints(QdrantClient qdrant, JdbcClient jdbc) {
        this.qdrant = qdrant;
        this.jdbc = jdbc;
    }

    public boolean exists(String collection) {
        return get(qdrant.collectionExistsAsync(collection));
    }

    /**
     * (Re)creates the collection, with a payload index on {@code seller} first if asked (so the HNSW graph Qdrant
     * builds afterwards knows about it), copies the points in, and waits until Qdrant reports it has finished
     * building its indexes.
     */
    public void load(String collection, boolean indexSeller) {
        if (exists(collection)) get(qdrant.deleteCollectionAsync(collection));
        get(qdrant.createCollectionAsync(collection,
                VectorParams.newBuilder().setSize(384).setDistance(Distance.Cosine).build()));
        if (indexSeller) {
            get(qdrant.createPayloadIndexAsync(collection, "seller", PayloadSchemaType.Integer, null, true, null, null));
        }
        long started = System.nanoTime();
        var batch = new ArrayList<PointStruct>(BATCH);
        // Closing the stream releases its result set and connection.
        try (var rows = jdbc.sql("SELECT id, cluster, seller, embedding::text AS vector FROM points ORDER BY id")
                .query((rs, n) -> PointStruct.newBuilder()
                        .setId(id(rs.getLong("id")))
                        .setVectors(vectors(Vectors.parse(rs.getString("vector"))))
                        .putAllPayload(Map.of("seller", value(rs.getInt("seller")), "cluster", value(rs.getInt("cluster"))))
                        .build())
                .stream()) {
            rows.forEach(point -> {
                batch.add(point);
                if (batch.size() == BATCH) {
                    get(qdrant.upsertAsync(collection, List.copyOf(batch)));
                    batch.clear();
                }
            });
        }
        if (!batch.isEmpty()) get(qdrant.upsertAsync(collection, List.copyOf(batch)));
        awaitIndexed(collection);
        log.info("Loaded {} into Qdrant collection {} in {} ms", info(collection).getPointsCount(), collection,
                (System.nanoTime() - started) / 1_000_000);
    }

    /** Qdrant builds HNSW graphs in the background ("optimizers"); status turns green when they are done. */
    private void awaitIndexed(String collection) {
        long deadline = System.nanoTime() + INDEXING_TIMEOUT.toNanos();
        while (info(collection).getStatus() != CollectionStatus.Green) {
            if (System.nanoTime() > deadline) throw new IllegalStateException(collection + " still indexing: " + info(collection));
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    public CollectionInfo info(String collection) {
        return get(qdrant.getCollectionInfoAsync(collection));
    }

    /**
     * What one query returned, and what Qdrant reports it cost (hardware reporting is switched on in compose.yaml and
     * the test container).
     *
     * @param payloadBytesRead bytes of point payloads Qdrant read from storage to evaluate the filter
     * @param cpu              Qdrant's own measure of compute spent, roughly bytes of vectors scored
     */
    public record Result(List<Long> ids, long payloadBytesRead, long cpu) {
    }

    /**
     * The k nearest points of one seller. {@code exact} makes Qdrant compare the query with every matching point: its
     * own ground truth, which the contract measures recall against. The raw gRPC call, because the client's
     * convenience method drops the usage report.
     */
    public Result nearest(String collection, float[] vector, int seller, int k, boolean exact) {
        var query = QueryPoints.newBuilder()
                .setCollectionName(collection)
                .setQuery(QueryFactory.nearest(vector))
                .setFilter(Filter.newBuilder().addMust(match("seller", seller)).build())
                .setParams(SearchParams.newBuilder().setExact(exact).build())
                .setLimit(k)
                .build();
        var response = get(qdrant.grpcClient().points().query(query));
        var hardware = response.getUsage().getHardware();
        return new Result(response.getResultList().stream().map(p -> p.getId().getNum()).toList(),
                hardware.getPayloadIoRead(), hardware.getCpu());
    }

    private static <T> T get(com.google.common.util.concurrent.ListenableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }
}

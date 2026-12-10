package com.engineeringwithspringboot.vectordatabases.qdrant;

import static com.engineeringwithspringboot.vectordatabases.web.Strategies.pick;

import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/**
 * Episode 10: {@code curl -XPUT 'localhost:8080/qdrant?strategy=qdrant-payload-index'} (copies the points in), then
 * {@code curl 'localhost:8080/qdrant/nearest?strategy=qdrant-payload-index&qid=1&seller=387'}.
 */
@RestController
@RequestMapping("/qdrant")
class QdrantController {

    record Collection(String name, long points, long indexedVectors, long segments, List<String> payloadIndexes) {
    }

    private final Map<String, SellerSearch> strategies;
    private final QdrantPoints qdrant;
    private final Points points;

    QdrantController(Map<String, SellerSearch> strategies, QdrantPoints qdrant, Points points) {
        this.strategies = strategies;
        this.qdrant = qdrant;
        this.points = points;
    }

    @PutMapping
    Collection load(@RequestParam String strategy) {
        var search = pick(strategies, strategy);
        qdrant.load(search.collection(), search.indexSeller());
        return collection(strategy);
    }

    /** What Qdrant reports about the collection: points, how many of them are in an HNSW graph, payload indexes. */
    @GetMapping
    Collection collection(@RequestParam String strategy) {
        var name = pick(strategies, strategy).collection();
        var info = qdrant.info(name);
        return new Collection(name, info.getPointsCount(), info.getIndexedVectorsCount(), info.getSegmentsCount(),
                List.copyOf(info.getPayloadSchemaMap().keySet()));
    }

    @GetMapping("/nearest")
    QdrantPoints.Result nearest(@RequestParam String strategy, @RequestParam int qid, @RequestParam int seller,
                       @RequestParam(defaultValue = "10") int k, @RequestParam(defaultValue = "false") boolean exact) {
        return qdrant.nearest(pick(strategies, strategy).collection(), Vectors.parse(points.query(qid).vector()), seller, k, exact);
    }
}

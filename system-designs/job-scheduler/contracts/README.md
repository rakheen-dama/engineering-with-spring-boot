# Contracts

What the services say to each other, as files. There is no shared Java module: each service has its own records for what
it sends and what it reads, so either side can change its code without the other.

| File | Between | Notes |
|---|---|---|
| [`openapi/schedule-service.yaml`](openapi/schedule-service.yaml) | users → gateway → schedule-service | the public API |
| [`events/run.schema.json`](events/run.schema.json) | schedule-service → `runs-fast`, `runs-slow` → worker-service | hidden until the run is due (`DelaySeconds`); also what is left in `runs-dead` |
| [`events/outcome.schema.json`](events/outcome.schema.json) | worker-service → `outcomes` → schedule-service | in any order, and more than once |

Every message carries the W3C `traceparent` as a message attribute. The queues belong to whoever reads them: worker-service
creates the `runs-*` queues, schedule-service `outcomes`.

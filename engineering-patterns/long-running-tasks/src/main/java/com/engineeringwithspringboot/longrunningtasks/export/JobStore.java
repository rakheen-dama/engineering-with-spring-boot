package com.engineeringwithspringboot.longrunningtasks.export;

import com.engineeringwithspringboot.longrunningtasks.LongTasksProperties;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Every SQL statement on {@code export_jobs}. Postgres is where a job's truth lives. */
@Component
public class JobStore {

    private final JdbcClient jdbc;
    private final int defaultPageMillis;

    public JobStore(JdbcClient jdbc, LongTasksProperties properties) {
        this.jdbc = jdbc;
        this.defaultPageMillis = properties.render().pageMillis();
    }

    /** Episode 1: the request itself is the worker, so the job starts out running. */
    public Job createRunning(String strategy, ExportRequest request) {
        long id = jdbc.sql("""
                        insert into export_jobs (strategy, account_id, pages, page_millis, queue, status, attempts, started_at)
                        values (:strategy, :account, :pages, :pageMillis, 'inline', 'PROCESSING', 1, now())
                        returning id
                        """)
                .param("strategy", strategy)
                .param("account", request.accountId())
                .param("pages", request.pages())
                .param("pageMillis", pageMillis(request))
                .query(Long.class).single();
        return new Job(id, strategy, request.accountId(), request.pages(), pageMillis(request), "inline",
                Job.Status.PROCESSING, 1);
    }

    /** Episodes 2-4: every submission is a new job. */
    public long create(String strategy, ExportRequest request, String queue) {
        return jdbc.sql("""
                        insert into export_jobs (strategy, account_id, pages, page_millis, queue, status)
                        values (:strategy, :account, :pages, :pageMillis, :queue, 'PENDING')
                        returning id
                        """)
                .param("strategy", strategy)
                .param("account", request.accountId())
                .param("pages", request.pages())
                .param("pageMillis", pageMillis(request))
                .param("queue", queue)
                .query(Long.class).single();
    }

    public record Created(long id, boolean isNew) {}

    /**
     * Episode 5: one job per idempotency key. Concurrent inserts with the same key wait on the
     * unique index; the losers insert nothing and read the winner's id instead.
     */
    @Transactional
    public Created createOnce(String strategy, ExportRequest request, String queue, String idempotencyKey) {
        var inserted = jdbc.sql("""
                        insert into export_jobs (strategy, account_id, pages, page_millis, queue, status, idempotency_key)
                        values (:strategy, :account, :pages, :pageMillis, :queue, 'PENDING', :key)
                        on conflict (strategy, idempotency_key) where idempotency_key is not null do nothing
                        returning id
                        """)
                .param("strategy", strategy)
                .param("account", request.accountId())
                .param("pages", request.pages())
                .param("pageMillis", pageMillis(request))
                .param("queue", queue)
                .param("key", idempotencyKey)
                .query(Long.class).optional();
        if (inserted.isPresent()) {
            return new Created(inserted.get(), true);
        }
        long existing = jdbc.sql("select id from export_jobs where strategy = :strategy and idempotency_key = :key")
                .param("strategy", strategy)
                .param("key", idempotencyKey)
                .query(Long.class).single();
        return new Created(existing, false);
    }

    /** The id is on the queue. Until this is set, the sweeper treats the job as not handed off. */
    public void markEnqueued(long id) {
        jdbc.sql("update export_jobs set enqueued_at = now() where id = :id").param("id", id).update();
    }

    /**
     * A worker takes a job. The attempt is counted <em>here</em>, before any work, because a
     * worker that dies mid-job never gets to report a failure. A job that has already used
     * {@code maxAttempts} is buried instead: status {@code DEAD}, our dead-letter queue.
     *
     * <p>Empty if the job is not ours to run: already finished or buried, or moved to another queue.
     */
    public Optional<Job> claim(long id, String strategy, String queue, int maxAttempts) {
        return jdbc.sql("""
                        update export_jobs
                           set status     = case when attempts >= :max then 'DEAD' else 'PROCESSING' end,
                               attempts   = case when attempts >= :max then attempts else attempts + 1 end,
                               started_at = now()
                         where id = :id and strategy = :strategy and queue = :queue
                           and status in ('PENDING', 'PROCESSING')
                        returning id, strategy, account_id, pages, page_millis, queue, status, attempts
                        """)
                .param("id", id)
                .param("strategy", strategy)
                .param("queue", queue)
                .param("max", maxAttempts)
                .query(JobStore::job).optional();
    }

    /**
     * Save the result and send the "your export is ready" notification, in one transaction.
     * Only the first worker to finish a job does either: a second copy of the same job (episode
     * 3's fixed lease) finds it already {@code COMPLETED}.
     */
    @Transactional
    public boolean complete(long id, String result) {
        int updated = jdbc.sql("""
                        update export_jobs set status = 'COMPLETED', completed_at = now(), result = :result
                         where id = :id and status = 'PROCESSING'
                        """)
                .param("id", id).param("result", result).update();
        if (updated == 1) {
            jdbc.sql("""
                            insert into notifications (job_id, account_id, message)
                            select id, account_id, 'Your export is ready: ' || result from export_jobs where id = :id
                            """)
                    .param("id", id).update();
        }
        return updated == 1;
    }

    /** Episode 7: an overrun job goes back to PENDING on another queue. The cut-short run is not an attempt. */
    public void moveToQueue(long id, String queue) {
        jdbc.sql("""
                        update export_jobs
                           set queue = :queue, status = 'PENDING', attempts = attempts - 1, enqueued_at = null
                         where id = :id and status = 'PROCESSING'
                        """)
                .param("id", id).param("queue", queue).update();
    }

    public record Unqueued(long id, String queue) {}

    /**
     * Episode 2: PENDING jobs that were saved at least {@code age} ago and never reached the
     * queue. {@code FOR UPDATE SKIP LOCKED}: with several sweepers, each takes different rows.
     * Call inside a transaction and mark each one enqueued once it is pushed.
     */
    public List<Unqueued> lockNotEnqueued(String strategy, Duration age, int limit) {
        return jdbc.sql("""
                        select id, queue from export_jobs
                         where strategy = :strategy and status = 'PENDING' and enqueued_at is null
                           and created_at < now() - :ageMillis * interval '1 millisecond'
                         order by created_at
                         limit :limit
                           for update skip locked
                        """)
                .param("strategy", strategy)
                .param("ageMillis", age.toMillis())
                .param("limit", limit)
                .query((rs, n) -> new Unqueued(rs.getLong("id"), rs.getString("queue")))
                .list();
    }

    /** Episode 4: take a job out of the dead-letter queue. The sweeper hands it to a worker again. */
    public boolean redrive(long id) {
        return jdbc.sql("""
                        update export_jobs set status = 'PENDING', attempts = 0, enqueued_at = null, started_at = null
                         where id = :id and status = 'DEAD'
                        """)
                .param("id", id).update() == 1;
    }

    public Optional<JobView> find(long id) {
        return jdbc.sql("select * from export_jobs where id = :id").param("id", id).query(JobStore::view).optional();
    }

    public List<JobView> byStatus(String strategy, Job.Status status, int limit) {
        return jdbc.sql("select * from export_jobs where strategy = :strategy and status = :status order by id limit :limit")
                .param("strategy", strategy).param("status", status.name()).param("limit", limit)
                .query(JobStore::view).list();
    }

    public List<JobView> forAccount(long accountId) {
        return jdbc.sql("select * from export_jobs where account_id = :account order by id")
                .param("account", accountId).query(JobStore::view).list();
    }

    public record Profile(long accountId, long exports, OffsetDateTime lastExportAt) {}

    /** The cheap request that shares the web tier with exports (episode 1's k6 run measures it). */
    public Profile profile(long accountId) {
        return jdbc.sql("""
                        select count(*) as exports, max(completed_at) as last_export_at
                          from export_jobs where account_id = :account
                        """)
                .param("account", accountId)
                .query((rs, n) -> new Profile(accountId, rs.getLong("exports"),
                        rs.getObject("last_export_at", OffsetDateTime.class)))
                .single();
    }

    private int pageMillis(ExportRequest request) {
        return request.pageMillis() != null ? request.pageMillis() : defaultPageMillis;
    }

    private static Job job(ResultSet rs, int row) throws SQLException {
        return new Job(rs.getLong("id"), rs.getString("strategy"), rs.getLong("account_id"), rs.getInt("pages"),
                rs.getInt("page_millis"), rs.getString("queue"), Job.Status.valueOf(rs.getString("status")),
                rs.getInt("attempts"));
    }

    private static JobView view(ResultSet rs, int row) throws SQLException {
        return new JobView(rs.getLong("id"), rs.getString("strategy"), rs.getLong("account_id"), rs.getInt("pages"),
                rs.getString("queue"), Job.Status.valueOf(rs.getString("status")), rs.getInt("attempts"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("completed_at", OffsetDateTime.class), rs.getString("result"));
    }
}

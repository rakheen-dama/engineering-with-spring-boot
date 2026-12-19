package com.engineeringwithspringboot.showcase.youtube.video.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Clips in any status, without storage: as rows, then through the internal API as processing-service does it. */
public final class TestClips {

    public static final String FINGERPRINT = "ab".repeat(32);

    private final JdbcClient jdbc;
    private final Api api;

    public TestClips(JdbcClient jdbc, Api api) {
        this.jdbc = jdbc;
        this.api = api;
    }

    /** A row with that status, at version 5. Storage knows nothing of it. */
    public UUID in(String status, String maker) {
        var id = UUID.randomUUID();
        boolean uploaded = !status.matches("opening|unfinished|finishing|discarded");
        var processing = Api.JSON.readTree(Contract.example("published")).required("processing").toString();
        jdbc.sql("""
                INSERT INTO clips (id, maker, title, summary, status, version, size_bytes, fingerprint, upload_id, uploaded_at,
                                   ready_at, length_seconds, published, refusal_reason, refusal_text, processing)
                VALUES (:id, :maker, 'Centring the clay', 'Two hands, slow wheel', :status, 5, 12000000, :fingerprint, :upload,
                        CASE WHEN :uploaded THEN now() END, CASE WHEN :status = 'ready' THEN now() END,
                        CASE WHEN :status = 'ready' THEN 90 END,
                        CASE WHEN :status = 'ready' THEN '{"playlist":"master.m3u8","still":"still.jpg","sound":true,"bytes":7340032,
                          "qualities":[{"name":"720p","width":1280,"height":720,"bitsPerSecond":2810000}]}'::jsonb END,
                        CASE WHEN :status = 'refused' THEN 'damaged' END, CASE WHEN :status = 'refused' THEN 'Damaged.' END,
                        CASE WHEN :status IN ('ready', 'refused') THEN cast(:processing AS jsonb) END)""")
                .param("id", id).param("maker", maker).param("status", status).param("fingerprint", FINGERPRINT)
                .param("upload", status.equals("opening") ? null : "no-such-upload", java.sql.Types.VARCHAR)
                .param("uploaded", uploaded).param("processing", processing).update();
        return id;
    }

    /** Published through the internal API, 90 s long. */
    public UUID ready(String maker) {
        var id = in("uploaded", maker);
        assertThat(api.start(id).status()).isEqualTo(200);
        assertThat(api.published(id, published(90)).status()).isEqualTo(204);
        return id;
    }

    public static String published(double lengthSeconds) {
        return Contract.example("published").replace("\"lengthSeconds\": 12.0", "\"lengthSeconds\": " + lengthSeconds);
    }

    public static String refusal(String reason, String text) {
        return "{\"reason\":\"" + reason + "\",\"text\":\"" + text + "\",\"processing\":"
                + Api.JSON.readTree(Contract.example("published")).required("processing") + "}";
    }

    /** Everything about it happened that much earlier. */
    public void age(UUID clip, String interval) {
        assertThat(jdbc.sql("UPDATE clips SET changed_at = changed_at - cast(:by AS interval),"
                        + " touched_at = touched_at - cast(:by AS interval) WHERE id = :id")
                .param("by", interval).param("id", clip).update()).isOne();
    }
}

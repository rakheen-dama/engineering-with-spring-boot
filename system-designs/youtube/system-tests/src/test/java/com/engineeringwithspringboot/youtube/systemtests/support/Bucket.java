package com.engineeringwithspringboot.youtube.systemtests.support;

import java.net.URI;
import java.util.List;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.MultipartUpload;

/** What object storage itself holds for a system's bucket (read with the S3 API, not through the services). */
public final class Bucket {

    private static final S3Client S3 = S3Client.builder()
            .endpointOverride(URI.create(Infra.rustfs()))
            .region(Region.US_EAST_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("rustfsadmin", "rustfsadmin")))
            .forcePathStyle(true)
            .build();

    private Bucket() {
    }

    /** Multipart uploads under {@code prefix} that were started and neither completed nor aborted. */
    public static List<String> openUploads(String bucket, String prefix) {
        return S3.listMultipartUploads(b -> b.bucket(bucket).prefix(prefix)).uploads().stream()
                .map(MultipartUpload::uploadId).toList();
    }

    public static long size(String bucket, String key) {
        return S3.headObject(b -> b.bucket(bucket).key(key)).contentLength();
    }
}

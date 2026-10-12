package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.config.ObjectStorageProperties;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import org.springframework.stereotype.Component;
import okhttp3.OkHttpClient;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** 知识导入专属 MinIO 适配器；不记录对象键和底层响应。 */
@Component
public class DocumentImportObjectStorage {

    private final MinioClient minio;
    private final OkHttpClient httpClient;
    private final ObjectStorageProperties properties;

    public DocumentImportObjectStorage(ObjectStorageProperties properties) {
        this.properties = properties;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(2))
                .writeTimeout(java.time.Duration.ofSeconds(5))
                .readTimeout(java.time.Duration.ofSeconds(5))
                .build();
        this.minio = minioClient(java.time.Duration.ofSeconds(5));
    }

    public void put(Path file, long size, String format, String objectKey) throws Exception {
        ensureBucket();
        try (InputStream input = Files.newInputStream(file)) {
            minio.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .stream(input, size, -1)
                    .contentType("pdf".equals(format) ? "application/pdf"
                            : "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                    .build());
        }
    }

    public void put(Path file, long size, String format, String objectKey,
                    DocumentImportRequestBudget budget) throws Exception {
        ensureBucket(budget);
        long putTimeoutMillis = budget.requireRemainingMillis(2_000);
        try (InputStream input = Files.newInputStream(file)) {
            minioClient(java.time.Duration.ofMillis(Math.min(5_000, putTimeoutMillis)))
                    .putObject(PutObjectArgs.builder()
                            .bucket(properties.getBucket())
                            .object(objectKey)
                            .stream(input, size, -1)
                            .contentType("pdf".equals(format) ? "application/pdf"
                                    : "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                            .build());
        }
    }

    public void delete(String objectKey) throws Exception {
        minio.removeObject(RemoveObjectArgs.builder().bucket(properties.getBucket()).object(objectKey).build());
    }

    private void ensureBucket() throws Exception {
        if (minio.bucketExists(BucketExistsArgs.builder().bucket(properties.getBucket()).build())) return;
        try {
            minio.makeBucket(MakeBucketArgs.builder().bucket(properties.getBucket()).build());
        } catch (Exception concurrentCreate) {
            if (!minio.bucketExists(BucketExistsArgs.builder().bucket(properties.getBucket()).build())) {
                throw concurrentCreate;
            }
        }
    }

    private void ensureBucket(DocumentImportRequestBudget budget) throws Exception {
        long timeoutMillis = Math.min(1_000, budget.requireRemainingMillis(2_000));
        if (minioClient(java.time.Duration.ofMillis(timeoutMillis))
                .bucketExists(BucketExistsArgs.builder().bucket(properties.getBucket()).build())) return;
        try {
            long createTimeoutMillis = Math.min(1_000, budget.requireRemainingMillis(2_000));
            minioClient(java.time.Duration.ofMillis(createTimeoutMillis))
                    .makeBucket(MakeBucketArgs.builder().bucket(properties.getBucket()).build());
        } catch (Exception concurrentCreate) {
            long checkTimeoutMillis = Math.min(1_000, budget.requireRemainingMillis(2_000));
            if (!minioClient(java.time.Duration.ofMillis(checkTimeoutMillis))
                    .bucketExists(BucketExistsArgs.builder().bucket(properties.getBucket()).build())) {
                throw concurrentCreate;
            }
        }
    }

    private MinioClient minioClient(java.time.Duration callTimeout) {
        return MinioClient.builder()
                .endpoint(properties.getEndpoint())
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .httpClient(httpClient.newBuilder().callTimeout(callTimeout).build())
                .build();
    }
}

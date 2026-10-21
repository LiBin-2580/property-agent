package com.propertyagent.server.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveBucketArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.messages.Item;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;

@Testcontainers
class MinioSdkIntegrationTest {

    private static final String ACCESS_KEY = "p013-minio-test";
    private static final String SECRET_KEY = "p013-minio-test-secret";
    private static final int API_PORT = 9000;

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>(
            DockerImageName.parse("minio/minio:RELEASE.2025-09-07T16-13-09Z"))
            .withEnv("MINIO_ROOT_USER", ACCESS_KEY)
            .withEnv("MINIO_ROOT_PASSWORD", SECRET_KEY)
            .withCommand("server", "/data")
            .withExposedPorts(API_PORT)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(API_PORT)
                    .forStatusCode(200).withStartupTimeout(Duration.ofSeconds(90)));

    @Test
    void sdkCanCreateUploadReadStatListAndRemoveObjects() throws Exception {
        try (MinioClient client = MinioClient.builder()
                .endpoint("http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(API_PORT))
                .credentials(ACCESS_KEY, SECRET_KEY)
                .build()) {
            String bucket = "p013-" + UUID.randomUUID().toString().replace("-", "");
            String object = "roundtrip.txt";
            byte[] content = "MinIO SDK round trip after security update"
                    .getBytes(StandardCharsets.UTF_8);
            boolean bucketCreated = false;
            boolean objectUploaded = false;

            try {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                bucketCreated = true;
                client.putObject(PutObjectArgs.builder().bucket(bucket).object(object)
                        .stream(new ByteArrayInputStream(content), content.length, -1)
                        .contentType("text/plain")
                        .build());
                objectUploaded = true;

                assertEquals(content.length,
                        client.statObject(StatObjectArgs.builder().bucket(bucket).object(object).build())
                                .size());
                try (InputStream downloaded = client.getObject(
                        GetObjectArgs.builder().bucket(bucket).object(object).build())) {
                    assertArrayEquals(content, downloaded.readAllBytes());
                }

                boolean found = false;
                for (var result : client.listObjects(
                        ListObjectsArgs.builder().bucket(bucket).recursive(true).build())) {
                    Item listed = result.get();
                    if (object.equals(listed.objectName())) {
                        found = true;
                        break;
                    }
                }
                assertTrue(found, "uploaded object must appear in bucket listing");

                client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(object).build());
                client.removeBucket(RemoveBucketArgs.builder().bucket(bucket).build());
                bucketCreated = false;
            } finally {
                if (bucketCreated) {
                    if (objectUploaded) {
                        client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(object).build());
                    }
                    client.removeBucket(RemoveBucketArgs.builder().bucket(bucket).build());
                }
            }
        }
    }
}

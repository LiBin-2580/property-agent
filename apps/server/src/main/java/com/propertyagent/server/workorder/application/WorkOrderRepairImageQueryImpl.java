package com.propertyagent.server.workorder.application;

import com.propertyagent.server.config.ObjectStorageProperties;
import com.propertyagent.server.workorder.api.WorkOrderRepairAttachments;
import com.propertyagent.server.workorder.api.WorkOrderRepairImageQuery;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
class WorkOrderRepairImageQueryImpl implements WorkOrderRepairImageQuery {
    private static final Logger log = LoggerFactory.getLogger(WorkOrderRepairImageQueryImpl.class);
    private static final int MAX_SOURCE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_INLINE_BYTES = 512 * 1024;
    private static final int MAX_SOURCE_EDGE = 8192;
    private static final long MAX_SOURCE_PIXELS = 16_000_000;
    private static final int TARGET_EDGE = 768;

    private final WorkOrderRepairAttachments attachments;
    private final WorkOrderRepository repository;
    private final MinioClient minio;
    private final ObjectStorageProperties storage;
    private final boolean enabled;

    WorkOrderRepairImageQueryImpl(WorkOrderRepairAttachments attachments, WorkOrderRepository repository,
            MinioClient minio, ObjectStorageProperties storage,
            @Value("${REPAIR_VISION_ENABLED:false}") boolean enabled) {
        this.attachments = attachments;
        this.repository = repository;
        this.minio = minio;
        this.storage = storage;
        this.enabled = enabled;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Image> read(UUID tenantId, UUID communityId, UUID workOrderId) {
        if (!enabled) return List.of();
        var images = new ArrayList<Image>();
        for (UUID id : attachments.resolvedIds(tenantId, communityId, workOrderId)) {
            var metadata = repository.findAttachment(tenantId, id)
                    .filter(file -> workOrderId.equals(file.getWorkOrderId())
                            && communityId.equals(file.getCommunityId())
                            && file.getSizeBytes() != null
                            && file.getSizeBytes() > 0
                            && file.getSizeBytes() <= MAX_SOURCE_BYTES)
                    .orElse(null);
            if (metadata == null) continue;
            try (var input = minio.getObject(GetObjectArgs.builder()
                    .bucket(storage.getBucket()).object(metadata.getObjectKey()).build())) {
                byte[] source = input.readNBytes(MAX_SOURCE_BYTES + 1);
                byte[] output = prepareImage(source);
                if (output != null) {
                    images.add(new Image("image/jpeg", Base64.getEncoder().encodeToString(output)));
                }
            } catch (Exception ex) {
                log.warn("repair_attachment_unavailable type={}", ex.getClass().getSimpleName());
            }
        }
        return List.copyOf(images);
    }

    static byte[] prepareImage(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_SOURCE_BYTES) return null;
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"JPEG".equalsIgnoreCase(format) && !"PNG".equalsIgnoreCase(format)) return null;
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_SOURCE_EDGE || height > MAX_SOURCE_EDGE
                        || (long) width * height > MAX_SOURCE_PIXELS) return null;
                int sampling = Math.max(1, Math.max(width, height) / TARGET_EDGE);
                ImageReadParam params = reader.getDefaultReadParam();
                params.setSourceSubsampling(sampling, sampling, 0, 0);
                BufferedImage decoded = reader.read(0, params);
                return encodePixels(decoded);
            } finally {
                reader.dispose();
            }
        }
    }

    private static byte[] encodePixels(BufferedImage source) throws IOException {
        double scale = Math.min(1.0, (double) TARGET_EDGE / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) (source.getWidth() * scale));
        int height = Math.max(1, (int) (source.getHeight() * scale));
        var clean = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = clean.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        var output = new ByteArrayOutputStream();
        return ImageIO.write(clean, "JPEG", output) && output.size() <= MAX_INLINE_BYTES
                ? output.toByteArray() : null;
    }
}

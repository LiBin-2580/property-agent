package com.propertyagent.server.operations.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** C09 公告接口的协议字段；不包含手机号或任意账号读取参数。 */
public final class OwnerNotificationDtos {
    private OwnerNotificationDtos() { }

    public record Audience(@NotBlank String scope, List<UUID> buildingIds, List<UUID> ownerAccountIds) { }

    public record Draft(@NotBlank @Size(max = 100) String title,
                        @NotBlank @Size(max = 1000) String content,
                        @NotNull @Valid Audience audience) { }

    public record Submit(@NotBlank @Size(max = 100) String title,
                         @NotBlank @Size(max = 1000) String content,
                         @NotNull @Valid Audience audience,
                         @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String previewFingerprint) { }

    public record Recipient(UUID ownerAccountId, String contactName) { }
    public record Preview(int recipientCount, List<Recipient> recipients, String previewFingerprint) { }
    public record Item(UUID ownerAccountId, String status, String errorCode, Instant processedAt) { }
    public record Batch(UUID id, String title, String content, String status, int recipientCount,
                        int sentCount, int skippedCount, int failedCount, int pendingCount,
                        Instant acceptedAt, Instant completedAt, List<Item> items) { }
    public record Notice(UUID id, UUID batchId, String title, String content, Instant sentAt) { }
    public record NoticePage(long offset, int limit, long total, List<Notice> items) { }
}

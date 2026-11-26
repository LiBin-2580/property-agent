package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeCitation;
import com.propertyagent.server.knowledge.repository.KnowledgeRevisionRepository;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 引用落地核验（P018 §6.3，确定性，不调用模型）。
 *
 * <p>对 {@code quote} 与来源正文执行确定性归一化（Unicode NFKC、去除换行与控制字符、
 * 折叠连续空白）后做子串匹配；未命中即 {@code verified = false}，由审核发布服务
 * 强制拦截（{@code 409 UNVERIFIED_CITATION}）。</p>
 */
@Component
public class KnowledgeCitationVerifierService {

    private final KnowledgeRevisionRepository revisions;

    public KnowledgeCitationVerifierService(KnowledgeRevisionRepository revisions) {
        this.revisions = revisions;
    }

    /**
     * 重新计算并持久化某修订版全部引用的核验状态。
     *
     * @return 核验后的引用列表（顺序稳定）
     */
    public List<KnowledgeCitation> verifyAll(UUID tenantId, UUID communityId, UUID versionId) {
        List<KnowledgeCitation> citations = revisions.listCitations(tenantId, communityId, versionId);
        List<KnowledgeCitation> verified = new ArrayList<>(citations.size());
        for (KnowledgeCitation citation : citations) {
            boolean verifiedNow = verify(tenantId, communityId, citation);
            if (verifiedNow != citation.verified()) {
                revisions.updateCitationVerified(tenantId, communityId, citation.id(), verifiedNow);
            }
            verified.add(new KnowledgeCitation(citation.id(), citation.versionId(),
                    citation.sectionId(), citation.sourceType(), citation.sourceRefId(),
                    citation.sourceRefText(), citation.locator(), citation.quote(),
                    verifiedNow, citation.sourceArchived()));
        }
        return verified;
    }

    private boolean verify(UUID tenantId, UUID communityId, KnowledgeCitation citation) {
        if (citation.sourceRefId() == null || citation.quote() == null
                || citation.quote().isBlank()) {
            return false;
        }
        String source = switch (citation.sourceType()) {
            case KnowledgeCitation.SOURCE_IMPORT_DOCUMENT ->
                    revisions.findSourceDocumentText(tenantId, communityId, citation.sourceRefId())
                            .orElse(null);
            case KnowledgeCitation.SOURCE_ARTICLE ->
                    revisions.findVersionContent(tenantId, communityId, citation.sourceRefId())
                            .orElse(null);
            default -> null;
        };
        if (source == null) {
            return false;
        }
        return normalize(source).contains(normalize(citation.quote()));
    }

    /** NFKC → 去控制字符/换行 → 折叠空白 → 去首尾空白。 */
    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        StringBuilder builder = new StringBuilder(normalized.length());
        boolean pendingSpace = false;
        for (int index = 0; index < normalized.length(); ) {
            int codePoint = normalized.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)) {
                pendingSpace = builder.length() > 0;
                continue;
            }
            if (pendingSpace) {
                builder.append(' ');
                pendingSpace = false;
            }
            builder.appendCodePoint(codePoint);
        }
        return builder.toString();
    }
}

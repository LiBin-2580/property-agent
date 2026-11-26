package com.propertyagent.server.knowledge.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 知识缺口脱敏与指纹归一化单测（P018 §5.2.4）。 */
class KnowledgeGapRedactorTest {

    @Test
    void redact_replacesStrongIdentifiers() {
        String redacted = KnowledgeGapRedactor.redact(
                "3栋2单元501的物业费怎么交？手机 13812345678，身份证 110101199001011234，"
                        + "卡号 6222021234567890123，账号：88886666");

        assertFalse(redacted.contains("13812345678"));
        assertFalse(redacted.contains("110101199001011234"));
        assertFalse(redacted.contains("6222021234567890123"));
        assertFalse(redacted.contains("88886666"));
        assertFalse(redacted.contains("3栋2单元501"));
        assertTrue(redacted.contains("[手机号]"));
        assertTrue(redacted.contains("[身份证号]"));
        assertTrue(redacted.contains("[银行卡号]"));
        assertTrue(redacted.contains("[账号]"));
        assertTrue(redacted.contains("[房号]"));
    }

    @Test
    void redact_collapsesWhitespaceAndTruncates() {
        String redacted = KnowledgeGapRedactor.redact("物业费   怎么交\n\n谢谢");

        assertEquals("物业费 怎么交 谢谢", redacted);

        String longQuestion = "问".repeat(KnowledgeGapRedactor.MAX_SAMPLE_CHARS + 100);
        assertEquals(KnowledgeGapRedactor.MAX_SAMPLE_CHARS,
                KnowledgeGapRedactor.redact(longQuestion).length());
    }

    @Test
    void redact_handlesBlankInput() {
        assertEquals("", KnowledgeGapRedactor.redact(null));
        assertEquals("", KnowledgeGapRedactor.redact("   "));
    }

    @Test
    void fingerprint_normalizesWidthCaseWhitespaceAndPunctuation() {
        String base = KnowledgeGapRedactor.fingerprint("物业费怎么交");

        assertEquals(base, KnowledgeGapRedactor.fingerprint("物业费　怎么交？"));
        assertEquals(base, KnowledgeGapRedactor.fingerprint(" 物业费，怎么交！ "));
        assertEquals(KnowledgeGapRedactor.fingerprint("Parking Fee"),
                KnowledgeGapRedactor.fingerprint("parking  fee!"));
        assertEquals(64, base.length());
    }

    @Test
    void fingerprint_distinguishesDifferentQuestions() {
        assertNotEquals(KnowledgeGapRedactor.fingerprint("物业费怎么交"),
                KnowledgeGapRedactor.fingerprint("停车位怎么申请"));
    }
}

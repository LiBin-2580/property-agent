package com.propertyagent.server.knowledge.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 知识缺口样本的确定性脱敏与指纹归一化（P018 §5.2.4）。
 *
 * <p>只做强标识符替换（手机号/身份证/银行卡/房号/证件类长数字），不尝试识别中文姓名——
 * 姓名由人工在缺口处理环节确认。归一化只折叠大小写、空白与标点，保证同一问题的口语
 * 变体（全角/半角、空格差异）落到同一指纹。</p>
 */
public final class KnowledgeGapRedactor {

    /** 脱敏样本入库长度上限（远超运营查看所需）。 */
    static final int MAX_SAMPLE_CHARS = 500;

    private static final String PHONE_PLACEHOLDER = "[手机号]";
    private static final String ID_CARD_PLACEHOLDER = "[身份证号]";
    private static final String BANK_CARD_PLACEHOLDER = "[银行卡号]";
    private static final String ROOM_PLACEHOLDER = "[房号]";
    private static final String ACCOUNT_PLACEHOLDER = "[账号]";

    /** 先脱敏身份证（含 X 校验位），避免被 16～19 位数字规则抢先匹配。 */
    private static final Pattern ID_CARD = Pattern.compile("(?<![0-9Xx])\\d{17}[0-9Xx](?![0-9Xx])");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
    private static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)\\d{16,19}(?!\\d)");
    private static final Pattern ACCOUNT = Pattern.compile(
            "((?:账号|账户|卡号)[:：\\s]*)[0-9]{6,}");
    private static final Pattern ROOM_NUMBER = Pattern.compile(
            "\\d{1,4}\\s*(?:栋|幢|号楼)(?:\\s*\\d{1,4}\\s*(?:单元|室|号))?(?:\\s*\\d{1,4})?"
                    + "|\\d{1,4}\\s*单元(?:\\s*\\d{1,4})?"
                    + "|\\d{1,4}\\s*(?:室|号)(?!\\d)"
                    + "|\\d{1,4}-\\d{1,4}-\\d{1,4}");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private KnowledgeGapRedactor() {
    }

    /** 强标识符脱敏样本（折叠空白后截断，绝不回显原始号码）。 */
    public static String redact(String question) {
        if (question == null || question.isBlank()) {
            return "";
        }
        String redacted = question;
        redacted = ID_CARD.matcher(redacted).replaceAll(ID_CARD_PLACEHOLDER);
        redacted = PHONE.matcher(redacted).replaceAll(PHONE_PLACEHOLDER);
        redacted = BANK_CARD.matcher(redacted).replaceAll(BANK_CARD_PLACEHOLDER);
        redacted = ACCOUNT.matcher(redacted).replaceAll("$1" + ACCOUNT_PLACEHOLDER);
        redacted = ROOM_NUMBER.matcher(redacted).replaceAll(ROOM_PLACEHOLDER);
        redacted = WHITESPACE.matcher(redacted).replaceAll(" ").trim();
        if (redacted.length() > MAX_SAMPLE_CHARS) {
            redacted = redacted.substring(0, MAX_SAMPLE_CHARS);
        }
        return redacted;
    }

    /**
     * 归一化指纹：NFKC + 小写 + 仅保留字母与数字，SHA-256 十六进制（64 位，匹配
     * {@code knowledge_gap.fingerprint VARCHAR(64)}）。
     */
    public static String fingerprint(String question) {
        String normalized = normalize(question);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 not available", failure);
        }
    }

    static String normalize(String question) {
        if (question == null) {
            return "";
        }
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        StringBuilder builder = new StringBuilder(normalized.length());
        normalized.codePoints()
                .filter(Character::isLetterOrDigit)
                .forEach(builder::appendCodePoint);
        return builder.toString();
    }
}

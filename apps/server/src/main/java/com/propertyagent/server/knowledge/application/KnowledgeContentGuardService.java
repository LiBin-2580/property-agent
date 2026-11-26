package com.propertyagent.server.knowledge.application;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 确定性内容护栏（P018 §6.3）：PII 与动态业务事实扫描。
 *
 * <p>只返回稳定的告警代码，不回显命中的原文，避免把敏感内容再写进响应或日志。
 * 中文姓名命中交由人工审核确认，不做自动判定。</p>
 */
@Component
public class KnowledgeContentGuardService {

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)");
    private static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)\\d{16,19}(?!\\d)");
    private static final Pattern ROOM_NUMBER = Pattern.compile(
            "\\d{1,4}\\s*(栋|幢|号楼)\\s*\\d{1,4}\\s*(单元|室)|\\d{1,4}\\s*室");
    private static final List<Pattern> DYNAMIC_FACTS = List.of(
            Pattern.compile("欠费\\s*\\d+(\\.\\d+)?\\s*元"),
            Pattern.compile("账单号|缴费流水|应收金额\\s*\\d+"),
            Pattern.compile("余额\\s*\\d+(\\.\\d+)?\\s*元"));

    /** 扫描结果：去重且顺序稳定的告警代码。 */
    public record Warnings(List<String> piiWarnings, List<String> dynamicFactWarnings) {
    }

    public Warnings scan(String contentMd) {
        String content = contentMd == null ? "" : contentMd;
        Set<String> pii = new LinkedHashSet<>();
        if (PHONE.matcher(content).find()) {
            pii.add("PHONE_NUMBER");
        }
        if (ID_CARD.matcher(content).find()) {
            pii.add("ID_CARD");
        }
        if (BANK_CARD.matcher(content).find()) {
            pii.add("BANK_CARD");
        }
        if (ROOM_NUMBER.matcher(content).find()) {
            pii.add("ROOM_NUMBER");
        }
        List<String> dynamicFacts = new ArrayList<>();
        if (DYNAMIC_FACTS.stream().anyMatch(pattern -> pattern.matcher(content).find())) {
            dynamicFacts.add("DYNAMIC_BILLING_FACT");
        }
        return new Warnings(List.copyOf(pii), List.copyOf(dynamicFacts));
    }
}

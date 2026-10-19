package com.propertyagent.server.collection.application;

import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** 每日扫描与人工批量触达共用的确定性催缴文案。 */
@Component
public class CollectionReminderTemplates {

    public String templateId(int stage) {
        return stage == 30 ? "COLLECTION_LETTER_V1" : "COL_REMIND_V1_D" + stage;
    }

    public String businessKey(UUID tenantId, CollectionBillingQueryService.BillInfo bill, int stage) {
        return "collection_reminder:" + tenantId + ":" + bill.billId() + ":D" + stage
                + ":" + bill.dueDate().plusDays(stage);
    }

    public String content(int stage, CollectionBillingQueryService.BillInfo bill) {
        String feeName = "PROPERTY_FEE".equals(bill.feeType()) ? "物业费" : "停车费";
        return switch (stage) {
            case 1 -> String.format("尊敬的业主，您有一笔%s已逾期1天，金额%s元，请及时缴纳。", feeName, bill.unpaidAmount());
            case 7 -> String.format("尊敬的业主，您有一笔%s已逾期7天，金额%s元。请尽快缴纳。", feeName, bill.unpaidAmount());
            case 15 -> String.format("尊敬的业主，您有一笔%s已逾期15天，金额%s元。欢迎与物业服务中心沟通协商。", feeName, bill.unpaidAmount());
            case 30 -> String.format("正式催缴通知：您有一笔%s已逾期超过30天，金额%s元，请尽快与物业服务中心联系处理。",
                    feeName, bill.unpaidAmount());
            default -> throw new IllegalArgumentException("催缴阶段无效");
        };
    }
}

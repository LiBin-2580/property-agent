package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertThrows;

class DocumentImportRequestBudgetTest {

    @Test
    void expiredBudgetRejectsStartingAnotherDatabaseTransaction() throws InterruptedException {
        DocumentImportRequestBudget budget = new DocumentImportRequestBudget(Duration.ofMillis(1));
        Thread.sleep(5);
        assertThrows(BusinessException.class, budget::transactionTimeoutSeconds);
    }
}

package com.propertyagent.server.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.transaction.CannotCreateTransactionException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTest {

    @Test
    void multipartLimitUsesInvalidFileProblemInsteadOfGenericInternalError() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ProblemDetail result = handler.handleMaxUploadSize(
                new MaxUploadSizeExceededException(10L * 1024 * 1024));

        assertEquals(HttpStatus.BAD_REQUEST.value(), result.getStatus());
        assertEquals("INVALID_FILE", result.getTitle());
        assertEquals("INVALID_FILE", result.getProperties().get("code"));
    }

    @Test
    void databaseConnectionFailureUsesServiceUnavailableProblem() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ProblemDetail result = handler.handleGeneric(
                new CannotCreateTransactionException("Could not open JDBC Connection"));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), result.getStatus());
        assertEquals("SERVICE_UNAVAILABLE", result.getTitle());
        assertEquals("SERVICE_UNAVAILABLE", result.getProperties().get("code"));
    }
}

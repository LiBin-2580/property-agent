package com.propertyagent.server.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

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
}

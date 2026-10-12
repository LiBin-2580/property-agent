package com.propertyagent.server.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalExceptionHandlerTest {

    private static MockHttpServletRequest knowledgeListGet() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/knowledge/articles");
        request.setQueryString("keyword=%E6%8E%A2%E9%92%88%E8%AF%8DXYZ&status=BAD");
        return request;
    }

    private static MockHttpServletRequest otherGet() {
        return new MockHttpServletRequest("GET", "/api/v1/knowledge/articles/some-id");
    }

    @Test
    void multipartLimitUsesInvalidFileProblemInsteadOfGenericInternalError() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ProblemDetail result = handler.handleMaxUploadSize(
                new MaxUploadSizeExceededException(10L * 1024 * 1024),
                new MockHttpServletRequest("POST", "/api/v1/other/import"));

        assertEquals(HttpStatus.BAD_REQUEST.value(), result.getStatus());
        assertEquals("INVALID_FILE", result.getTitle());
        assertEquals("INVALID_FILE", result.getProperties().get("code"));
    }

    @Test
    void knowledgeImportMultipartLimitUsesSpecificSafeProblem() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ProblemDetail result = handler.handleMaxUploadSize(new MaxUploadSizeExceededException(10L * 1024 * 1024),
                new MockHttpServletRequest("POST", "/api/v1/knowledge/documents/import"));
        assertEquals(HttpStatus.BAD_REQUEST.value(), result.getStatus());
        assertEquals("FILE_TOO_LARGE", result.getTitle());
        assertEquals("FILE_TOO_LARGE", result.getProperties().get("code"));
    }

    @Test
    void databaseConnectionFailureUsesServiceUnavailableProblem() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ProblemDetail result = handler.handleGeneric(
                new CannotCreateTransactionException("Could not open JDBC Connection"), otherGet());

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), result.getStatus());
        assertEquals("SERVICE_UNAVAILABLE", result.getTitle());
        assertEquals("SERVICE_UNAVAILABLE", result.getProperties().get("code"));
    }

    // ---------- P016-B04 11.b：知识列表固定安全响应与日志脱敏边界 ----------

    @Test
    void knowledgeListGenericErrorReturnsFixed500WithoutDetails() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ProblemDetail result = handler.handleGeneric(
                new IllegalStateException("SQL: SELECT ... LIKE '%探针词XYZ%'"), knowledgeListGet());

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR.value(), result.getStatus());
        assertEquals("服务内部错误", result.getDetail());
        String body = result.toString();
        assertTrue(!body.contains("探针词XYZ"), "500 响应不得携带查询词/异常 message");
    }

    @Test
    void knowledgeListDbFailureStillReturns503Problem() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ProblemDetail result = handler.handleGeneric(
                new CannotCreateTransactionException("Could not open JDBC Connection"), knowledgeListGet());

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), result.getStatus());
        assertEquals("SERVICE_UNAVAILABLE", result.getProperties().get("code"));
    }

    @Test
    void knowledgeListTypeMismatchFallsBackToFixedValidation400() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        // 类型绑定失败兜底：知识列表固定 400（正常路径已被 String 接收+业务校验拦截）
        ProblemDetail result = handler.handleBadRequest(
                new MethodArgumentTypeMismatchException("not-a-number", String.class, "offset",
                        null, new IllegalArgumentException()), knowledgeListGet());

        assertEquals(HttpStatus.BAD_REQUEST.value(), result.getStatus());
        assertEquals("知识列表查询参数无效", result.getDetail());
        assertEquals("VALIDATION_FAILED", result.getProperties().get("code"));
        String body = result.toString();
        assertTrue(!body.contains("not-a-number"), "兜底 400 不得携带 rejectedValue");
    }

    @Test
    void otherOperationsKeepExistingBadRequestShape() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ProblemDetail result = handler.handleBadRequest(
                new MethodArgumentTypeMismatchException("bad", String.class, "id", null,
                        new IllegalArgumentException()), otherGet());

        assertEquals(HttpStatus.BAD_REQUEST.value(), result.getStatus());
        assertEquals("请求格式错误", result.getDetail(), "其他 operation 400 现状语义不变");
    }

    @Test
    void knowledgeListValidationExceptionUsesFixedDetailNotFieldMessages() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        org.springframework.web.method.annotation.HandlerMethodValidationException ex =
                org.mockito.Mockito.mock(
                        org.springframework.web.method.annotation.HandlerMethodValidationException.class);
        org.mockito.Mockito.when(ex.getAllErrors()).thenReturn(java.util.List.of());

        ProblemDetail result = handler.handleMethodValidation(ex, knowledgeListGet());

        assertEquals(HttpStatus.BAD_REQUEST.value(), result.getStatus());
        assertEquals("知识列表查询参数无效", result.getDetail());
        assertEquals("VALIDATION_FAILED", result.getProperties().get("code"));
    }
}

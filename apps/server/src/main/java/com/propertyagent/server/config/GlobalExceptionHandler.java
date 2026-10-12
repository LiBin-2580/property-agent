package com.propertyagent.server.config;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.InfrastructureFailureSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.URI;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * 全局异常处理骨架：统一返回 RFC 9457 Problem Details。
 *
 * <p>所有 API 错误响应使用 {@code application/problem+json}（System Design §6.3）；
 * 业务异常映射稳定错误码（编码约定 §2.4）；500 级错误记录服务端日志，
 * 客户端只收到通用信息。</p>
 *
 * <p>知识列表（P016-B04 11.b）参数绑定/校验兜底与日志脱敏：仅对
 * {@code GET /api/v1/knowledge/articles} 生效（URI 精确匹配，不波及详情等
 * 其他 operation），错误 detail 固定安全文案、日志不含查询词/异常 message/
 * 堆栈/SQL 绑定值（M0 取证 evidence §3）。</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 知识列表固定安全 400：不含 rejectedValue/查询词/SQL（契约 listKnowledgeArticles 400）。 */
    private static final String KNOWLEDGE_LIST_BAD_REQUEST_DETAIL = "知识列表查询参数无效";

    @ExceptionHandler(BusinessException.class)
    public ProblemDetail handleBusiness(BusinessException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(ex.getStatus(), ex.getMessage());
        pd.setType(URI.create("urn:problem:" + ex.getCode().toLowerCase(Locale.ROOT)));
        pd.setTitle(ex.getCode());
        pd.setProperty("code", ex.getCode());
        return pd;
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail handleNotFound(NoResourceFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "资源不存在");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ProblemDetail handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex,
                                                HttpServletResponse response) {
        if (ex.getSupportedHttpMethods() != null) {
            String allow = ex.getSupportedHttpMethods().stream()
                    .map(HttpMethod::name)
                    .collect(Collectors.joining(", "));
            response.setHeader("Allow", allow);
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.METHOD_NOT_ALLOWED, "请求方法不支持");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining("; "));
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        pd.setTitle("参数校验失败");
        return pd;
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ProblemDetail handleMissingHeader(MissingRequestHeaderException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "缺少必填请求头: " + ex.getHeaderName());
        pd.setTitle("VALIDATION_FAILED");
        pd.setProperty("code", "VALIDATION_FAILED");
        return pd;
    }

    @ExceptionHandler(org.springframework.web.method.annotation.HandlerMethodValidationException.class)
    public ProblemDetail handleMethodValidation(org.springframework.web.method.annotation.HandlerMethodValidationException ex,
                                                HttpServletRequest request) {
        // 知识列表兜底：该路径参数全部 String 接收+业务校验，正常不落到这里；
        // 一旦漏网也绝不输出字段错误消息（可能含 rejectedValue/查询词）。
        if (isKnowledgeListQuery(request)) {
            return knowledgeListBadRequest();
        }
        String detail = ex.getAllErrors().stream()
                .map(e -> e.getDefaultMessage() != null ? e.getDefaultMessage() : e.toString())
                .collect(java.util.stream.Collectors.joining("; "));
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        pd.setTitle("VALIDATION_FAILED");
        pd.setProperty("code", "VALIDATION_FAILED");
        return pd;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ProblemDetail handleBadRequest(Exception ex, HttpServletRequest request) {
        if (isKnowledgeListQuery(request)) {
            return knowledgeListBadRequest();
        }
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "请求格式错误");
        pd.setTitle("请求格式错误");
        return pd;
    }

    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    public ProblemDetail handleDuplicateKey(org.springframework.dao.DuplicateKeyException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "数据重复，请检查唯一字段");
        pd.setType(URI.create("urn:problem:duplicate_key"));
        pd.setTitle("DUPLICATE_KEY");
        pd.setProperty("code", "DUPLICATE_KEY");
        return pd;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ProblemDetail handleMaxUploadSize(MaxUploadSizeExceededException ex,
                                              HttpServletRequest request) {
        if (isKnowledgeDocumentImport(request)) {
            return problem(HttpStatus.BAD_REQUEST, "FILE_TOO_LARGE", "文件大小超过 10 MiB 限制");
        }
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "附件大小超过限制");
        pd.setType(URI.create("urn:problem:invalid_file"));
        pd.setTitle("INVALID_FILE");
        pd.setProperty("code", "INVALID_FILE");
        return pd;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleGeneric(Exception ex, HttpServletRequest request) {
        if (InfrastructureFailureSupport.isDatabaseUnavailable(ex)) {
            if (isKnowledgeListQuery(request)) {
                log.warn("数据库连接不可用，MVC API 返回 503（知识列表，已脱敏）：uri={} cause={}",
                        request.getRequestURI(), ex.getClass().getName());
            } else {
                log.warn("数据库连接不可用，MVC API 返回 503", ex);
            }
            return InfrastructureFailureSupport.serviceUnavailableProblem();
        }
        if (isKnowledgeListQuery(request) || isKnowledgeDocumentImport(request)) {
            // 知识列表敏感参数保护：不打印异常 message/堆栈（MyBatis 异常含 SQL 与绑定参数值）
            log.error("未处理异常（知识 API，已脱敏）：uri={} cause={}",
                    request.getRequestURI(), ex.getClass().getName());
        } else {
            log.error("未处理异常", ex);
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "服务内部错误");
    }

    /** 知识列表 GET 列表请求（URI 精确匹配；不含详情/{id} 等其他 operation）。 */
    private static boolean isKnowledgeListQuery(HttpServletRequest request) {
        return request != null
                && "GET".equals(request.getMethod())
                && "/api/v1/knowledge/articles".equals(request.getRequestURI());
    }

    private static boolean isKnowledgeDocumentImport(HttpServletRequest request) {
        return request != null
                && "POST".equals(request.getMethod())
                && "/api/v1/knowledge/documents/import".equals(request.getRequestURI());
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create("urn:problem:" + code.toLowerCase(Locale.ROOT)));
        pd.setTitle(code);
        pd.setProperty("code", code);
        return pd;
    }

    /** 知识列表固定安全 400（code=VALIDATION_FAILED；无 rejectedValue/查询词/SQL）。 */
    private static ProblemDetail knowledgeListBadRequest() {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                KNOWLEDGE_LIST_BAD_REQUEST_DETAIL);
        pd.setTitle("VALIDATION_FAILED");
        pd.setProperty("code", "VALIDATION_FAILED");
        return pd;
    }
}

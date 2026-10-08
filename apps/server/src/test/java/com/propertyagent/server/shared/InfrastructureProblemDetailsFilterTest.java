package com.propertyagent.server.shared;

import com.propertyagent.server.config.InfrastructureProblemDetailsConfig;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.transaction.TransactionSystemException;
import tools.jackson.databind.ObjectMapper;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureProblemDetailsFilterTest {

    private final InfrastructureProblemDetailsFilter filter =
            new InfrastructureProblemDetailsFilter(new ObjectMapper());

    @Test
    void databaseConnectionFailureBecomesSafe503ProblemDetails() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/community/last-edit");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
            throw new ServletException("session lookup failed",
                    new SQLException("connection refused; jdbc:postgresql://secret", "08001"));
        });

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), response.getStatus());
        assertTrue(MediaType.parseMediaType(response.getContentType())
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        String body = response.getContentAsString();
        assertTrue(body.contains("urn:problem:service_unavailable"));
        assertTrue(body.contains("SERVICE_UNAVAILABLE"));
        assertTrue(body.contains("服务暂时不可用，请稍后重试"));
        assertFalse(body.contains("connection refused"));
        assertFalse(body.contains("jdbc:postgresql"));
    }

    @Test
    void nonInfrastructureFailureIsPropagatedUnchanged() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/community/last-edit");
        MockHttpServletResponse response = new MockHttpServletResponse();
        ServletException failure = new ServletException("controller bug");

        ServletException propagated = assertThrows(ServletException.class,
                () -> filter.doFilter(request, response,
                        (servletRequest, servletResponse) -> { throw failure; }));

        assertSame(failure, propagated);
        assertEquals(200, response.getStatus());
    }

    @Test
    void committedResponseIsNotRewritten() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/community/last-edit");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.getWriter().write("already sent");
        response.flushBuffer();
        ServletException failure = new ServletException("database unavailable",
                new SQLException("connection refused", "08001"));

        ServletException propagated = assertThrows(ServletException.class,
                () -> filter.doFilter(request, response,
                        (servletRequest, servletResponse) -> { throw failure; }));

        assertSame(failure, propagated);
        assertTrue(response.isCommitted());
        assertEquals("already sent", response.getContentAsString());
    }

    @Test
    void filterRunsBeforeJdbcSessionRepositoryFilter() {
        FilterRegistrationBean<InfrastructureProblemDetailsFilter> registration =
                new InfrastructureProblemDetailsConfig()
                        .infrastructureProblemDetailsFilter(new ObjectMapper());

        assertTrue(registration.getOrder() < SessionRepositoryFilter.DEFAULT_ORDER);
        assertTrue(registration.getUrlPatterns().contains("/*"));
    }

    @Test
    void sqlConstraintFailuresAreNotClassifiedAsDatabaseUnavailable() {
        assertFalse(InfrastructureFailureSupport.isDatabaseUnavailable(
                new SQLException("duplicate key", "23505")));
        assertFalse(InfrastructureFailureSupport.isDatabaseUnavailable(
                new DataAccessResourceFailureException("statistics query failed")));
        assertTrue(InfrastructureFailureSupport.isDatabaseUnavailable(
                new DataAccessResourceFailureException("database unavailable",
                        new SQLException("connection refused", "08001"))));
    }

    @Test
    void rollbackFailureStillFindsSuppressedDatabaseTermination() {
        TransactionSystemException rollbackFailure = new TransactionSystemException(
                "JDBC rollback failed", new SQLException("connection is closed"));
        rollbackFailure.addSuppressed(new SQLException("terminating connection", "57P01"));

        assertTrue(InfrastructureFailureSupport.isDatabaseUnavailable(rollbackFailure));
        assertTrue(InfrastructureFailureSupport.isDatabaseUnavailable(
                new TransactionSystemException("JDBC rollback failed",
                        new SQLException("connection is closed"))));
        assertFalse(InfrastructureFailureSupport.isDatabaseUnavailable(
                new SQLException("statement timeout", "57014")));
    }
}

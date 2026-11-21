package com.propertyagent.server.agentbridge.financechat;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.ServiceAuthSigner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;

@Component
public class FinanceChatInterpreter {
    private static final String PATH = "/internal/runtime/staff-assistant/finance-intent";
    private final RestClient client;
    private final ServiceAuthSigner signer;
    private final JsonMapper json = JsonMapper.builder()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(com.fasterxml.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    public FinanceChatInterpreter(@Value("${agent-runtime.url:http://127.0.0.1:8081}") String endpoint,
                                  ServiceAuthSigner signer) {
        var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(4));
        this.client = RestClient.builder().baseUrl(endpoint).requestFactory(factory).build();
        this.signer = signer;
    }

    public record Intent(String kind, Integer year, Integer month, Integer days) {
        boolean valid() {
            if (kind == null || !Set.of("UNPAID", "OVERDUE", "CLARIFY").contains(kind)) return false;
            if ("UNPAID".equals(kind)) return month != null && month >= 1 && month <= 12
                    && (year == null || year >= 1000 && year <= 9999) && days == null;
            if ("OVERDUE".equals(kind)) return year == null && month == null && days != null && days >= 1 && days <= 3650;
            return year == null && month == null && days == null;
        }
    }
    private record Question(String question) {}

    public Intent interpret(String question) {
        try {
            byte[] body = json.writeValueAsBytes(new Question(question));
            return client.post().uri(PATH).contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> h.setAll(signer.sign("POST", PATH, body))).body(body)
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() != 200) throw unavailable();
                        byte[] bytes = response.getBody().readNBytes(1025);
                        if (bytes.length > 1024) throw unavailable();
                        Intent intent = json.readValue(bytes, Intent.class);
                        if (intent == null || !intent.valid()) throw unavailable();
                        return intent;
                    });
        } catch (Exception ignored) {
            throw unavailable();
        }
    }
    private static BusinessException unavailable() {
        return new BusinessException("SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                "暂时无法解析问题，请稍后重试。");
    }
}

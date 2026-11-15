package com.propertyagent.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.minio.Xml;
import io.minio.messages.ErrorResponse;
import org.junit.jupiter.api.Test;

class MinioXmlSecurityTest {

    @Test
    void xmlMessageDoesNotExpandSystemProperties() throws Exception {
        String propertyName = "p013.minio.xml.canary.20261021";
        String systemCanary = "system-property-must-not-be-expanded";
        String placeholder = "${" + propertyName + "}";
        String previousValue = System.getProperty(propertyName);
        System.setProperty(propertyName, systemCanary);
        try {
            String xml = """
                    <ErrorResponse>
                      <Code>AccessDenied</Code>
                      <Message>%s</Message>
                    </ErrorResponse>
                    """.formatted(placeholder);

            ErrorResponse response = Xml.unmarshal(ErrorResponse.class, xml);

            assertEquals(placeholder, response.message());
        } finally {
            if (previousValue == null) {
                System.clearProperty(propertyName);
            } else {
                System.setProperty(propertyName, previousValue);
            }
        }
    }
}

package com.equio.backend.emailintake.infrastructure;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PostalDeliveryWorkerTest {
    @Test
    void acceptsPostalHtmlLargerThanPublicApiLimits() throws Exception {
        var html = "x".repeat(40_000);
        var body = new ByteArrayInputStream(("{\"text\":\"Importe S/ 12.50\",\"html\":\"" + html + "\"}")
                .getBytes(StandardCharsets.UTF_8));
        var message = PostalDeliveryWorker.readPostalResponse(body);
        assertEquals("Importe S/ 12.50", message.path("text").asString());
        assertEquals(html.length(), message.path("html").asString().length());
    }

    @Test
    void rejectsOversizedPostalResponseBeforeParsing() throws Exception {
        assertNull(PostalDeliveryWorker.readPostalResponse(new ByteArrayInputStream(new byte[256 * 1024 + 1])));
    }

    @Test
    void logsSqlStateWithoutIncludingSensitiveExceptionMessages() {
        var failure = new IllegalStateException("email body", new SQLException("private value", "42501"));
        assertEquals("sql-42501", PostalDeliveryWorker.diagnostic(failure));
    }

    @Test
    void logsExceptionTypeInsteadOfItsMessage() {
        var failure = new IllegalStateException("secret", new IllegalArgumentException("private value"));
        assertEquals("IllegalArgumentException", PostalDeliveryWorker.diagnostic(failure));
    }
}

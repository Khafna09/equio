package com.equio.backend.emailintake.infrastructure;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PostalDeliveryWorkerTest {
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

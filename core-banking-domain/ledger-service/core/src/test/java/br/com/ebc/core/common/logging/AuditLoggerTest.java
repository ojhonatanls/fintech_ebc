// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.common.logging;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditLoggerTest {

    @Test
    void ocultaDadosPessoaisEControlaQuebrasDeLinha() {
        Logger logger = (Logger) LoggerFactory.getLogger(AuditLogger.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            new AuditLogger().logAction(
                    "AUTH", "LOGIN_cliente@ebc.com CPF 123.456.789-10\nnovo evento");

            String mensagem = appender.list.get(0).getFormattedMessage();
            assertTrue(mensagem.contains("[email-redigido]"));
            assertTrue(mensagem.contains("[documento-redigido]"));
            assertTrue(mensagem.contains("_novo evento"));
            assertFalse(mensagem.contains("cliente@ebc.com"));
            assertFalse(mensagem.contains("123.456.789-10"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}

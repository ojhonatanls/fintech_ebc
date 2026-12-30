// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.common.logging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
public class AuditLogger {

    private static final Logger logger = LoggerFactory.getLogger(AuditLogger.class);
    private static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern DOCUMENTO = Pattern.compile(
            "(?<!\\d)(?:\\d{11}|\\d{14}|\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}"
                    + "|\\d{2}\\.\\d{3}\\.\\d{3}/\\d{4}-\\d{2})(?!\\d)");
    private static final int TAMANHO_MAXIMO_CAMPO = 200;

    public void logAction(String user, String action) {
        logger.info("AUDIT user={} action={}", protegerCampo(user), protegerCampo(action));
    }

    private String protegerCampo(String valor) {
        if (valor == null) {
            return "<null>";
        }

        String seguro = valor.replaceAll("\\p{Cntrl}", "_");
        seguro = EMAIL.matcher(seguro).replaceAll("[email-redigido]");
        seguro = DOCUMENTO.matcher(seguro).replaceAll("[documento-redigido]");
        if (seguro.length() > TAMANHO_MAXIMO_CAMPO) {
            return seguro.substring(0, TAMANHO_MAXIMO_CAMPO);
        }
        return seguro;
    }
}

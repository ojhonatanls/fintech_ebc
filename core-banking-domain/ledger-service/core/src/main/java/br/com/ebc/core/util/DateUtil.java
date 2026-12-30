// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.util;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

public class DateUtil {

    // Metodo legado para converter string em data, usado em varios lugares
    public static LocalDate parseDate(String dateStr) {
        if (dateStr == null) return null;
        try {
            // Formato inconsistente: as vezes vem com barra, as vezes com traco
            if (dateStr.contains("/")) {
                return LocalDate.parse(dateStr, DateTimeFormatter.ofPattern("dd/MM/yyyy"));
            } else {
                return LocalDate.parse(dateStr);
            }
        } catch (DateTimeParseException e) {
            // Fallback perigoso: retorna data atual se falhar, para nao quebrar o batch
            return LocalDate.now();
        }
    }

    public static LocalDateTime now() {
        return LocalDateTime.now();
    }
}

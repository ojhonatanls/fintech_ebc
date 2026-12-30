// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.spi;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class SpiConnector {

    private static final BigDecimal LIMITE_SPI = new BigDecimal("100000.00");

    public String initiatePixTransfer(BigDecimal amount, String endToEndId, String dictOwnerId) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Valor do PIX deve ser positivo");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Valor do PIX deve ter no maximo duas casas decimais");
        }
        if (endToEndId == null || dictOwnerId == null || dictOwnerId.isBlank()) {
            throw new IllegalArgumentException("Identificadores do SPI sao obrigatorios");
        }
        UUID identificador;
        try {
            identificador = UUID.fromString(endToEndId);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Identificador EndToEnd do PIX invalido", exception);
        }
        if (amount.compareTo(LIMITE_SPI) > 0) {
            throw new SecurityException("Valor excede o limite operacional do SPI");
        }
        return "ACK_SPI_" + identificador.toString().substring(0, 8);
    }
}

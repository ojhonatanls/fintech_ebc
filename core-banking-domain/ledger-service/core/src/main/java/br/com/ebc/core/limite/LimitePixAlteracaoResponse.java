package br.com.ebc.core.limite;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record LimitePixAlteracaoResponse(
        Long id,
        String tipo,
        BigDecimal valorAnterior,
        BigDecimal valorSolicitado,
        String status,
        LocalDateTime solicitadoEm,
        LocalDateTime efetivoEm,
        LocalDateTime finalizadaEm) {
}

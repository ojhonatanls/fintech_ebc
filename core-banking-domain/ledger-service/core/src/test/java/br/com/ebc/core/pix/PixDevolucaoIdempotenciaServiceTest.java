// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PixDevolucaoIdempotenciaServiceTest {

    private static final UUID CHAVE =
            UUID.fromString("7848d208-1e1e-4e8d-a47c-d49642d1f099");
    private static final BigDecimal VALOR = new BigDecimal("30.00");
    private static final String REFUND_ID = "MED-PIX-001";
    private static final String FINGERPRINT = "a".repeat(64);

    @Mock
    private PixDevolucaoRepository repository;

    @Test
    void reservaUmaSolicitacaoNovaNaMesmaTransacaoDoLedger() {
        PixDevolucao pendente = devolucao(PixDevolucao.PROCESSANDO, null);
        when(repository.tentarReservar(
                REFUND_ID,
                100L,
                7L,
                CHAVE,
                FINGERPRINT,
                VALOR,
                "FRAUD"))
                .thenReturn(1);
        when(repository.findByChaveIdempotencia(CHAVE))
                .thenReturn(Optional.of(pendente));

        PixDevolucaoIdempotenciaService service =
                new PixDevolucaoIdempotenciaService(repository);
        PixDevolucaoIdempotenciaService.Reservation reservation =
                service.reservar(
                        CHAVE,
                        REFUND_ID,
                        100L,
                        7L,
                        VALOR,
                        "FRAUD",
                        FINGERPRINT);

        assertTrue(reservation.criada());
        assertEquals(PixDevolucao.PROCESSANDO, reservation.devolucao().getStatus());
        verify(repository).tentarReservar(
                REFUND_ID, 100L, 7L, CHAVE, FINGERPRINT, VALOR, "FRAUD");
    }

    @Test
    void retornaResultadoConcluidoParaRepeticaoDaMesmaChave() {
        PixDevolucao concluida = devolucao(PixDevolucao.CONCLUIDA, 301L);
        when(repository.tentarReservar(
                REFUND_ID,
                100L,
                7L,
                CHAVE,
                FINGERPRINT,
                VALOR,
                "FRAUD"))
                .thenReturn(0);
        when(repository.findByChaveIdempotencia(CHAVE))
                .thenReturn(Optional.of(concluida));
        when(repository.findByRefundId(REFUND_ID))
                .thenReturn(Optional.of(concluida));

        PixDevolucaoIdempotenciaService.Reservation reservation =
                new PixDevolucaoIdempotenciaService(repository).reservar(
                        CHAVE,
                        REFUND_ID,
                        100L,
                        7L,
                        VALOR,
                        "FRAUD",
                        FINGERPRINT);

        assertFalse(reservation.criada());
        assertEquals(301L, reservation.devolucao().getTransacaoDevolucaoId());
    }

    @Test
    void refundIdJaConcluidoDeduplicaUmaChaveDeTransporteDiferente() {
        UUID novaChave = UUID.fromString("18972d83-ff91-4eb6-b6b8-8af6801194d5");
        PixDevolucao concluida = devolucao(PixDevolucao.CONCLUIDA, 301L);
        when(repository.tentarReservar(
                REFUND_ID,
                100L,
                7L,
                novaChave,
                FINGERPRINT,
                VALOR,
                "FRAUD"))
                .thenReturn(0);
        when(repository.findByChaveIdempotencia(novaChave))
                .thenReturn(Optional.empty());
        when(repository.findByRefundId(REFUND_ID))
                .thenReturn(Optional.of(concluida));

        PixDevolucaoIdempotenciaService.Reservation reservation =
                new PixDevolucaoIdempotenciaService(repository).reservar(
                        novaChave,
                        REFUND_ID,
                        100L,
                        7L,
                        VALOR,
                        "FRAUD",
                        FINGERPRINT);

        assertFalse(reservation.criada());
        assertEquals(301L, reservation.devolucao().getTransacaoDevolucaoId());
    }

    @Test
    void rejeitaChaveReutilizadaComPedidoFinanceiroDiferente() {
        PixDevolucao existente = devolucao(PixDevolucao.CONCLUIDA, 301L);
        when(repository.tentarReservar(
                REFUND_ID,
                100L,
                7L,
                CHAVE,
                "b".repeat(64),
                VALOR,
                "FRAUD"))
                .thenReturn(0);
        when(repository.findByChaveIdempotencia(CHAVE))
                .thenReturn(Optional.of(existente));
        when(repository.findByRefundId(REFUND_ID))
                .thenReturn(Optional.of(existente));

        assertThrows(BusinessException.class, () ->
                new PixDevolucaoIdempotenciaService(repository).reservar(
                        CHAVE,
                        REFUND_ID,
                        100L,
                        7L,
                        VALOR,
                        "FRAUD",
                        "b".repeat(64)));
    }

    @Test
    void naoDevolveResultadoDeUmaReservaAindaEmProcessamento() {
        PixDevolucao pendente = devolucao(PixDevolucao.PROCESSANDO, null);
        when(repository.tentarReservar(
                REFUND_ID,
                100L,
                7L,
                CHAVE,
                FINGERPRINT,
                VALOR,
                "FRAUD"))
                .thenReturn(0);
        when(repository.findByChaveIdempotencia(CHAVE))
                .thenReturn(Optional.of(pendente));
        when(repository.findByRefundId(REFUND_ID))
                .thenReturn(Optional.of(pendente));

        assertThrows(BusinessException.class, () ->
                new PixDevolucaoIdempotenciaService(repository).reservar(
                        CHAVE,
                        REFUND_ID,
                        100L,
                        7L,
                        VALOR,
                        "FRAUD",
                        FINGERPRINT));
    }

    private PixDevolucao devolucao(String status, Long transacaoDevolucaoId) {
        PixDevolucao devolucao = new PixDevolucao();
        devolucao.setId(501L);
        devolucao.setRefundId(REFUND_ID);
        devolucao.setTransacaoOriginalId(100L);
        devolucao.setTransacaoDevolucaoId(transacaoDevolucaoId);
        devolucao.setClienteId(7L);
        devolucao.setChaveIdempotencia(CHAVE);
        devolucao.setFingerprint(FINGERPRINT);
        devolucao.setValor(VALOR);
        devolucao.setMotivo("FRAUD");
        devolucao.setStatus(status);
        devolucao.setCriadoEm(LocalDateTime.of(2026, 12, 12, 7, 5));
        return devolucao;
    }
}

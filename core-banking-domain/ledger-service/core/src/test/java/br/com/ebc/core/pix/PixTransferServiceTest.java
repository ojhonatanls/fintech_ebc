// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transferencia.TransferenciaRequest;
import br.com.ebc.core.transferencia.TransferenciaService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PixTransferServiceTest {

    @Mock
    private PixKeyService pixKeyService;

    @Mock
    private TransferenciaService transferenciaService;

    @InjectMocks
    private PixTransferService service;

    @Test
    void resolveChaveEExecutaTransferenciaComIdempotencia() {
        UUID chaveIdempotencia = UUID.randomUUID();
        Conta destino = new Conta();
        destino.setNumero("2002");
        Transacao transacao = new Transacao();
        when(pixKeyService.resolverContaDestino("favorecido@ebc.com")).thenReturn(destino);
        when(transferenciaService.transferirPix(any(), eq("titular@ebc.com"), eq(chaveIdempotencia)))
                .thenReturn(transacao);

        Transacao resposta = service.transferir(
                "titular@ebc.com",
                new PixTransferRequest("1001", "favorecido@ebc.com",
                        new BigDecimal("25.00"), "Aluguel"),
                chaveIdempotencia);

        ArgumentCaptor<TransferenciaRequest> requestCaptor =
                ArgumentCaptor.forClass(TransferenciaRequest.class);
        verify(transferenciaService).transferirPix(
                requestCaptor.capture(), eq("titular@ebc.com"), eq(chaveIdempotencia));
        assertEquals("1001", requestCaptor.getValue().contaOrigem());
        assertEquals("2002", requestCaptor.getValue().contaDestino());
        assertEquals(new BigDecimal("25.00"), requestCaptor.getValue().valor());
        assertSame(transacao, resposta);
    }

    @Test
    void rejeitaChaveVaziaAntesDeConsultarDict() {
        assertThrows(BusinessException.class, () -> service.transferir(
                "titular@ebc.com", new PixTransferRequest("1001", " ",
                        BigDecimal.ONE, null), UUID.randomUUID()));

        verify(pixKeyService, never()).resolverContaDestino(any());
        verify(transferenciaService, never()).transferirPix(any(), any(), any());
    }
}

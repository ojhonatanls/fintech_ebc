// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.infrastructure.email;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KafkaProducerServiceTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @InjectMocks
    private KafkaProducerService service;

    @Test
    void falhaDaPublicacaoPermaneceObservavelNoFuture() {
        CompletableFuture<SendResult<String, String>> envio = new CompletableFuture<>();
        when(kafkaTemplate.send("ebc-transacoes", "evento-ledger")).thenReturn(envio);

        CompletableFuture<SendResult<String, String>> resultado =
                service.enviarTransacao("evento-ledger");
        envio.completeExceptionally(new IllegalStateException("broker indisponivel"));

        assertThrows(CompletionException.class, resultado::join);
        verify(kafkaTemplate).send("ebc-transacoes", "evento-ledger");
    }

    @Test
    void rejeitaMensagemAusenteAntesDeChamarOBroker() {
        assertThrows(IllegalArgumentException.class, () -> service.enviarNotificacao(null));
        verifyNoInteractions(kafkaTemplate);
    }
}

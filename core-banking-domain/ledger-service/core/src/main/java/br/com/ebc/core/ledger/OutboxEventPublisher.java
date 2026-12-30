// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.infrastructure.email.KafkaProducerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;
import java.util.UUID;

@Component
public class OutboxEventPublisher {

    private static final Logger logger = LoggerFactory.getLogger(OutboxEventPublisher.class);

    private final OutboxEventService outboxService;
    private final KafkaProducerService kafkaProducer;

    public OutboxEventPublisher(
            OutboxEventService outboxService,
            KafkaProducerService kafkaProducer) {
        this.outboxService = outboxService;
        this.kafkaProducer = kafkaProducer;
    }

    @Scheduled(fixedDelayString = "${ebc.outbox.poll-interval-ms:1000}")
    public void publicarPendentes() {
        for (OutboxEvent evento : outboxService.reservarPendentes()) {
            publicar(evento);
        }
    }

    private void publicar(OutboxEvent evento) {
        UUID leaseToken = evento.getLeaseToken();
        try {
            CompletableFuture<?> publicacao = kafkaProducer.enviarTransacao(evento.getPayload());
            if (publicacao == null) {
                throw new IllegalStateException("Publicacao Kafka nao retornou confirmacao");
            }
            publicacao.whenComplete((resultado, falha) -> {
                try {
                    if (falha == null) {
                        outboxService.marcarPublicado(evento.getId(), leaseToken);
                    } else {
                        logger.warn("Falha ao publicar evento outbox {}", evento.getId(), falha);
                        outboxService.reagendar(
                                evento.getId(),
                                leaseToken,
                                falha.getClass().getSimpleName());
                    }
                } catch (RuntimeException e) {
                    logger.error("Nao foi possivel atualizar o estado do evento outbox {}", evento.getId(), e);
                }
            });
        } catch (RuntimeException e) {
            logger.warn("Falha ao iniciar publicacao do evento outbox {}", evento.getId(), e);
            outboxService.reagendar(
                    evento.getId(),
                    leaseToken,
                    e.getClass().getSimpleName());
        }
    }
}

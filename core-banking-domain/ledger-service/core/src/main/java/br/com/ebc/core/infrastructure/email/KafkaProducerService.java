// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.infrastructure.email;

import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;

@Service
public class KafkaProducerService {

    private static final Logger logger = LoggerFactory.getLogger(KafkaProducerService.class);
    private static final String TOPICO_TRANSACOES = "ebc-transacoes";
    private static final String TOPICO_NOTIFICACOES = "ebc-notificacoes";

    private final KafkaTemplate<String, String> kafkaTemplate;

    public KafkaProducerService(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public CompletableFuture<SendResult<String, String>> enviarTransacao(String mensagem) {
        return publicar(TOPICO_TRANSACOES, mensagem);
    }

    public CompletableFuture<SendResult<String, String>> enviarNotificacao(String mensagem) {
        return publicar(TOPICO_NOTIFICACOES, mensagem);
    }

    private CompletableFuture<SendResult<String, String>> publicar(String topico, String mensagem) {
        if (mensagem == null) {
            throw new IllegalArgumentException("A mensagem Kafka deve ser informada");
        }

        return kafkaTemplate.send(topico, mensagem).whenComplete((resultado, falha) -> {
            if (falha != null) {
                logger.error("Falha ao publicar evento no topico {}", topico, falha);
                return;
            }

            RecordMetadata metadata = resultado.getRecordMetadata();
            logger.debug("Evento publicado no topico {} particao {} offset {}",
                    topico, metadata.partition(), metadata.offset());
        });
    }
}

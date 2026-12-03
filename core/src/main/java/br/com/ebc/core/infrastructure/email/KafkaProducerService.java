package br.com.ebc.core.infrastructure.email;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

@Service
public class KafkaProducerService {

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    public void enviarTransacao(String mensagem) {
        kafkaTemplate.send("ebc-transacoes", mensagem);
        System.out.println("[KAFKA] Transacao enviada para fila: " + mensagem);
    }

    public void enviarNotificacao(String mensagem) {
        kafkaTemplate.send("ebc-notificacoes", mensagem);
        System.out.println("[KAFKA] Notificacao enviada para fila: " + mensagem);
    }
}

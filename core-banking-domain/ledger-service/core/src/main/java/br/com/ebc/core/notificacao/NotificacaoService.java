package br.com.ebc.core.notificacao;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class NotificacaoService {

    @Async
    public void enviarEmail(String destinatario, String assunto, String mensagem) {
        // Simulacao de envio lento
        try {
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        System.out.println("Enviando email para " + destinatario + ": " + assunto);
    }

    @Async
    public void enviarPush(Long clienteId, String mensagem) {
        System.out.println("Enviando notificacao push para cliente " + clienteId + ": " + mensagem);
    }
}

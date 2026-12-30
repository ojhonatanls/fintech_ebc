// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.notificacao;

import br.com.ebc.core.infrastructure.email.TransferenciaEmailTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class NotificacaoService {

    private final TransferenciaEmailTemplate transferenciaEmailTemplate;

    public NotificacaoService(TransferenciaEmailTemplate transferenciaEmailTemplate) {
        this.transferenciaEmailTemplate = transferenciaEmailTemplate;
    }

    public String prepararEmailConfirmacaoTransferencia(
            String nomeTitular, String valorFormatado, String contaDestino) {
        return transferenciaEmailTemplate.renderizar(nomeTitular, valorFormatado, contaDestino);
    }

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

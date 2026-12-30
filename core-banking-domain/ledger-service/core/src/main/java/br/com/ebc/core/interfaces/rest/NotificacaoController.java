// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.notificacao.NotificacaoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/notificacoes")
public class NotificacaoController {

    @Autowired
    private NotificacaoService notificacaoService;

    @PostMapping("/enviar-email")
    public ResponseEntity<?> enviarEmail(
            @RequestParam String destinatario,
            @RequestParam String assunto,
            @RequestParam String corpo) {
        
        notificacaoService.enviarEmail(destinatario, assunto, corpo);
        return ResponseEntity.ok("E-mail enviado para fila de processamento");
    }

    @PostMapping("/push/{clienteId}")
    public ResponseEntity<?> pushNotification(@PathVariable Long clienteId, @RequestBody String mensagem) {
        notificacaoService.enviarPush(clienteId, mensagem);
        return ResponseEntity.ok("Notificação push enviada");
    }
}

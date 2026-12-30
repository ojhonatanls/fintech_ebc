// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/webhooks")
public class WebhookController {

    @PostMapping("/pix-recebido")
    public ResponseEntity<?> receberNotificacaoPix(@RequestBody Object payload) {
        System.out.println("[WEBHOOK] PIX Recebido: " + payload);
        return ResponseEntity.ok("OK");
    }

    @PostMapping("/conciliacao-externa")
    public ResponseEntity<?> receberConciliacao(@RequestBody Object payload) {
        System.out.println("[WEBHOOK] Conciliação Externa: " + payload);
        return ResponseEntity.ok("OK");
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/bacen")
public class BacenController {

    @GetMapping("/status-spi")
    public ResponseEntity<?> statusSpi() {
        return ResponseEntity.ok(Map.of("operacional", true, "latencia_media_ms", 45));
    }

    @PostMapping("/reportar-transacao")
    public ResponseEntity<?> reportar(@RequestParam String endToEndId) {
        return ResponseEntity.ok("Transação reportada ao Banco Central");
    }
}

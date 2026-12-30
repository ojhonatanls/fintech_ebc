// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.gateway.GatewayPagamentoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/gateway-pagamentos")
public class GatewayPagamentoController {

    @Autowired
    private GatewayPagamentoService gatewayService;

    @PostMapping("/autorizar")
    public ResponseEntity<?> autorizar(
            @RequestParam String numeroCartao,
            @RequestParam String cvv,
            @RequestParam BigDecimal valor) {
        
        boolean autorizado = gatewayService.autorizarCompra(numeroCartao, cvv, valor);
        return ResponseEntity.ok(Map.of("autorizado", autorizado));
    }

    @PostMapping("/estornar/{transacaoId}")
    public ResponseEntity<?> estornar(@PathVariable String transacaoId) {
        try {
            gatewayService.estornarTransacao(transacaoId);
            return ResponseEntity.ok("Estorno processado");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.transferencia.TransferenciaRequest;
import br.com.ebc.core.transferencia.TransferenciaService;
import br.com.ebc.core.transacao.Transacao;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/transferencias")
public class TransferenciaController {

    @Autowired
    private TransferenciaService transferenciaService;

    @PostMapping
    public ResponseEntity<?> transferir(@RequestBody TransferenciaRequest request) {
        try {
            Transacao t = transferenciaService.transferir(request);
            return ResponseEntity.ok(t);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}

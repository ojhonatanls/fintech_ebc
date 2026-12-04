package br.com.ebc.core.transferencia;

import br.com.ebc.core.transacao.Transacao;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/transferencias")
public class TransferenciaController {

    @Autowired
    private TransferenciaService transferenciaService;

    @PostMapping
    public Transacao transferir(@RequestBody TransferenciaRequest request) {
        return transferenciaService.transferir(request);
    }
}

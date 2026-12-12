package br.com.ebc.core.limite;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequestMapping("/limites")
public class LimiteController {

    @Autowired
    private LimiteService limiteService;

    @Autowired
    private LimitePixConfiguracaoService limitePixConfiguracaoService;

    @GetMapping("/{contaId}")
    public BigDecimal restante(
            @PathVariable Long contaId,
            @AuthenticationPrincipal String emailTitular) {
        return limiteService.restante(contaId, emailTitular);
    }

    @GetMapping("/{contaId}/pix")
    public LimitePixResponse consultarLimitesPix(
            @PathVariable Long contaId,
            @AuthenticationPrincipal String emailTitular) {
        return limitePixConfiguracaoService.consultar(emailTitular, contaId);
    }

    @PutMapping("/{contaId}/pix")
    public LimitePixResponse solicitarLimitesPix(
            @PathVariable Long contaId,
            @AuthenticationPrincipal String emailTitular,
            @RequestBody LimitePixRequest request) {
        return limitePixConfiguracaoService.solicitar(emailTitular, contaId, request);
    }
}

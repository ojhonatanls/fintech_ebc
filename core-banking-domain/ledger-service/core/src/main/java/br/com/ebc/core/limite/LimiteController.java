package br.com.ebc.core.limite;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequestMapping("/limites")
public class LimiteController {

    @Autowired
    private LimiteService limiteService;

    @GetMapping("/{contaId}")
    public BigDecimal restante(@PathVariable Long contaId) {
        return limiteService.restante(contaId);
    }
}

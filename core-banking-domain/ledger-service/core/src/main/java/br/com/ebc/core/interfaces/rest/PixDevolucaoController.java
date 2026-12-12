package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.pix.PixDevolucaoRequest;
import br.com.ebc.core.pix.PixDevolucaoResponse;
import br.com.ebc.core.pix.PixDevolucaoService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/pix/devolucoes")
public class PixDevolucaoController {

    private final PixDevolucaoService pixDevolucaoService;

    public PixDevolucaoController(PixDevolucaoService pixDevolucaoService) {
        this.pixDevolucaoService = pixDevolucaoService;
    }

    @PostMapping
    public PixDevolucaoResponse devolver(
            @AuthenticationPrincipal String emailTitular,
            @RequestBody PixDevolucaoRequest request,
            @RequestHeader("Idempotency-Key") UUID chaveIdempotencia) {
        return pixDevolucaoService.devolver(
                emailTitular,
                request,
                chaveIdempotencia);
    }
}

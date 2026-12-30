// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transferencia.TransferenciaRequest;
import br.com.ebc.core.transferencia.TransferenciaService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class PixTransferService {

    private final PixKeyService pixKeyService;
    private final TransferenciaService transferenciaService;

    public PixTransferService(
            PixKeyService pixKeyService,
            TransferenciaService transferenciaService) {
        this.pixKeyService = pixKeyService;
        this.transferenciaService = transferenciaService;
    }

    @Transactional
    public Transacao transferir(String emailTitular, PixTransferRequest request, UUID chaveIdempotencia) {
        if (request == null || request.chaveDestino() == null || request.chaveDestino().isBlank()) {
            throw new BusinessException("Chave PIX de destino obrigatoria");
        }

        Conta destino = pixKeyService.resolverContaDestino(request.chaveDestino());
        TransferenciaRequest transferencia = new TransferenciaRequest(
                request.contaOrigem(),
                destino.getNumero(),
                request.valor(),
                request.descricao());
        return transferenciaService.transferirPix(transferencia, emailTitular, chaveIdempotencia);
    }
}

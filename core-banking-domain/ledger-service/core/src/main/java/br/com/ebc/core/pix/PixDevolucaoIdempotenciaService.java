// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

@Service
public class PixDevolucaoIdempotenciaService {

    private final PixDevolucaoRepository repository;

    public PixDevolucaoIdempotenciaService(PixDevolucaoRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Reservation reservar(
            UUID chaveIdempotencia,
            String refundId,
            Long transacaoOriginalId,
            Long clienteId,
            BigDecimal valor,
            String motivo,
            String fingerprint) {
        int inseridos = repository.tentarReservar(
                refundId,
                transacaoOriginalId,
                clienteId,
                chaveIdempotencia,
                fingerprint,
                valor,
                motivo);
        if (inseridos == 1) {
            PixDevolucao criada = repository.findByChaveIdempotencia(chaveIdempotencia)
                    .orElseThrow(() -> new IllegalStateException(
                            "A reserva PIX não ficou visível na transação atual."));
            return new Reservation(criada, true);
        }
        if (inseridos != 0) {
            throw new IllegalStateException("A reserva PIX retornou uma contagem inválida.");
        }

        Optional<PixDevolucao> porChave =
                repository.findByChaveIdempotencia(chaveIdempotencia);
        Optional<PixDevolucao> porRefund =
                repository.findByRefundId(refundId);
        if (porChave.isPresent()
                && porRefund.isPresent()
                && !porChave.get().getId().equals(porRefund.get().getId())) {
            throw new BusinessException(
                    "A chave de idempotência e o refundId pertencem a devoluções diferentes.");
        }

        PixDevolucao existente = porChave.orElseGet(
                () -> porRefund.orElseThrow(() -> new BusinessException(
                        "A devolução concorrente não foi encontrada para consulta.")));
        if (!fingerprint.equals(existente.getFingerprint())) {
            throw new BusinessException(
                    "A chave idempotente ou o refundId já foi usado com outro pedido.");
        }
        if (!PixDevolucao.CONCLUIDA.equals(existente.getStatus())) {
            throw new BusinessException(
                    "A devolução com esta chave ainda está sendo processada.");
        }
        return new Reservation(existente, false);
    }

    public record Reservation(PixDevolucao devolucao, boolean criada) {
    }
}

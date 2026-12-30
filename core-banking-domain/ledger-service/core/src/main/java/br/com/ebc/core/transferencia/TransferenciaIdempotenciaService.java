// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transferencia;

import br.com.ebc.core.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class TransferenciaIdempotenciaService {

    private final JdbcTemplate jdbcTemplate;

    public TransferenciaIdempotenciaService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<Long> reservarOuConsultar(
            UUID chaveIdempotencia,
            Long clienteId,
            String contaOrigem,
            String contaDestino,
            String valor,
            String descricao,
            String tipoTransacao) {
        if (chaveIdempotencia == null) {
            throw new BusinessException("Cabecalho Idempotency-Key obrigatorio.");
        }

        String fingerprint = fingerprint(
                clienteId, contaOrigem, contaDestino, valor, descricao, tipoTransacao);
        int inseridas = jdbcTemplate.update(
                "INSERT INTO transferencia_idempotencia "
                        + "(chave_idempotencia, fingerprint) VALUES (?, ?) "
                        + "ON CONFLICT (chave_idempotencia) DO NOTHING",
                chaveIdempotencia,
                fingerprint);
        if (inseridas == 1) {
            return Optional.empty();
        }

        return jdbcTemplate.queryForObject(
                "SELECT fingerprint, transacao_id FROM transferencia_idempotencia "
                        + "WHERE chave_idempotencia = ?",
                (resultado, linha) -> {
                    if (!fingerprint.equals(resultado.getString("fingerprint"))) {
                        throw new BusinessException(
                                "Idempotency-Key ja utilizada em outra transferencia.");
                    }
                    long transacaoId = resultado.getLong("transacao_id");
                    if (resultado.wasNull()) {
                        throw new BusinessException("Transferencia com esta chave ainda esta sendo processada.");
                    }
                    return Optional.of(transacaoId);
                },
                chaveIdempotencia);
    }

    public void vincularTransacao(UUID chaveIdempotencia, Long transacaoId) {
        int atualizadas = jdbcTemplate.update(
                "UPDATE transferencia_idempotencia SET transacao_id = ? "
                        + "WHERE chave_idempotencia = ? AND transacao_id IS NULL",
                transacaoId,
                chaveIdempotencia);
        if (atualizadas != 1) {
            throw new BusinessException("Nao foi possivel concluir a reserva de idempotencia.");
        }
    }

    private String fingerprint(
            Long clienteId,
            String contaOrigem,
            String contaDestino,
            String valor,
            String descricao,
            String tipoTransacao) {
        String conteudo = String.join("\u001F",
                String.valueOf(clienteId),
                contaOrigem,
                contaDestino,
                valor,
                descricao == null ? "" : descricao,
                tipoTransacao);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(conteudo.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponivel", e);
        }
    }
}

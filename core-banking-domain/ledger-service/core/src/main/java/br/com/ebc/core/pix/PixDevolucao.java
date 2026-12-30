// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "pix_devolucao",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_pix_devolucao_refund_id", columnNames = "refund_id"),
                @UniqueConstraint(
                        name = "uk_pix_devolucao_idempotencia",
                        columnNames = "chave_idempotencia"),
                @UniqueConstraint(
                        name = "uk_pix_devolucao_transacao",
                        columnNames = "transacao_devolucao_id")
        })
public class PixDevolucao {

    public static final String PROCESSANDO = "PROCESSANDO";
    public static final String CONCLUIDA = "CONCLUIDA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "refund_id", nullable = false, length = 100)
    private String refundId;

    @Column(name = "transacao_original_id", nullable = false)
    private Long transacaoOriginalId;

    @Column(name = "transacao_devolucao_id")
    private Long transacaoDevolucaoId;

    @Column(name = "cliente_id", nullable = false)
    private Long clienteId;

    @Column(name = "chave_idempotencia", nullable = false)
    private UUID chaveIdempotencia;

    @Column(name = "fingerprint", nullable = false, length = 64)
    private String fingerprint;

    @Column(name = "valor", nullable = false, precision = 15, scale = 2)
    private BigDecimal valor;

    @Column(name = "motivo", nullable = false, length = 30)
    private String motivo;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "criado_em", nullable = false)
    private LocalDateTime criadoEm;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getRefundId() {
        return refundId;
    }

    public void setRefundId(String refundId) {
        this.refundId = refundId;
    }

    public Long getTransacaoOriginalId() {
        return transacaoOriginalId;
    }

    public void setTransacaoOriginalId(Long transacaoOriginalId) {
        this.transacaoOriginalId = transacaoOriginalId;
    }

    public Long getTransacaoDevolucaoId() {
        return transacaoDevolucaoId;
    }

    public void setTransacaoDevolucaoId(Long transacaoDevolucaoId) {
        this.transacaoDevolucaoId = transacaoDevolucaoId;
    }

    public Long getClienteId() {
        return clienteId;
    }

    public void setClienteId(Long clienteId) {
        this.clienteId = clienteId;
    }

    public UUID getChaveIdempotencia() {
        return chaveIdempotencia;
    }

    public void setChaveIdempotencia(UUID chaveIdempotencia) {
        this.chaveIdempotencia = chaveIdempotencia;
    }

    public String getFingerprint() {
        return fingerprint;
    }

    public void setFingerprint(String fingerprint) {
        this.fingerprint = fingerprint;
    }

    public BigDecimal getValor() {
        return valor;
    }

    public void setValor(BigDecimal valor) {
        this.valor = valor;
    }

    public String getMotivo() {
        return motivo;
    }

    public void setMotivo(String motivo) {
        this.motivo = motivo;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getCriadoEm() {
        return criadoEm;
    }

    public void setCriadoEm(LocalDateTime criadoEm) {
        this.criadoEm = criadoEm;
    }
}

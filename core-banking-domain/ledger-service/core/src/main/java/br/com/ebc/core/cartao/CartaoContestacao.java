// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "cartao_contestacao")
public class CartaoContestacao {
    public static final String ABERTA = "ABERTA";
    public static final String ACEITA = "ACEITA";
    public static final String NEGADA = "NEGADA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "contestacao_id", nullable = false, unique = true)
    private UUID contestacaoId;
    @Column(name = "chave_idempotencia", nullable = false, unique = true)
    private UUID chaveIdempotencia;
    @Column(name = "transacao_original_id", nullable = false)
    private Long transacaoOriginalId;
    @Column(name = "cartao_id", nullable = false)
    private Long cartaoId;
    @Column(nullable = false)
    private BigDecimal valor;
    @Column(nullable = false)
    private String motivo;
    @Column(nullable = false)
    private String status;
    @Column(name = "aberta_em", nullable = false)
    private LocalDateTime abertaEm;
    @Column(name = "decidida_em")
    private LocalDateTime decididaEm;
    @Column
    private String resolucao;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public UUID getContestacaoId() { return contestacaoId; }
    public void setContestacaoId(UUID contestacaoId) { this.contestacaoId = contestacaoId; }
    public UUID getChaveIdempotencia() { return chaveIdempotencia; }
    public void setChaveIdempotencia(UUID chaveIdempotencia) { this.chaveIdempotencia = chaveIdempotencia; }
    public Long getTransacaoOriginalId() { return transacaoOriginalId; }
    public void setTransacaoOriginalId(Long transacaoOriginalId) { this.transacaoOriginalId = transacaoOriginalId; }
    public Long getCartaoId() { return cartaoId; }
    public void setCartaoId(Long cartaoId) { this.cartaoId = cartaoId; }
    public BigDecimal getValor() { return valor; }
    public void setValor(BigDecimal valor) { this.valor = valor; }
    public String getMotivo() { return motivo; }
    public void setMotivo(String motivo) { this.motivo = motivo; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getAbertaEm() { return abertaEm; }
    public void setAbertaEm(LocalDateTime abertaEm) { this.abertaEm = abertaEm; }
    public LocalDateTime getDecididaEm() { return decididaEm; }
    public void setDecididaEm(LocalDateTime decididaEm) { this.decididaEm = decididaEm; }
    public String getResolucao() { return resolucao; }
    public void setResolucao(String resolucao) { this.resolucao = resolucao; }
}

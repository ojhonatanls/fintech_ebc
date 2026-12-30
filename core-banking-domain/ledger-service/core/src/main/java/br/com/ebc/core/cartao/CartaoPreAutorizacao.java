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
@Table(name = "cartao_pre_autorizacao")
public class CartaoPreAutorizacao {
    public static final String ABERTA = "ABERTA";
    public static final String PARCIALMENTE_CAPTURADA = "PARCIALMENTE_CAPTURADA";
    public static final String CAPTURADA = "CAPTURADA";
    public static final String CANCELADA = "CANCELADA";
    public static final String EXPIRADA = "EXPIRADA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "retencao_id", nullable = false, unique = true)
    private UUID retencaoId;
    @Column(name = "cartao_id", nullable = false)
    private Long cartaoId;
    @Column(name = "chave_rede", nullable = false)
    private String chaveRede;
    @Column(name = "valor_autorizado", nullable = false)
    private BigDecimal valorAutorizado;
    @Column(name = "valor_capturado", nullable = false)
    private BigDecimal valorCapturado;
    @Column(nullable = false)
    private String status;
    @Column(name = "expira_em", nullable = false)
    private LocalDateTime expiraEm;
    @Column(name = "criado_em", nullable = false)
    private LocalDateTime criadoEm;
    @Column(name = "atualizado_em", nullable = false)
    private LocalDateTime atualizadoEm;
    @Column(nullable = false)
    private Integer versao;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public UUID getRetencaoId() { return retencaoId; }
    public void setRetencaoId(UUID retencaoId) { this.retencaoId = retencaoId; }
    public Long getCartaoId() { return cartaoId; }
    public void setCartaoId(Long cartaoId) { this.cartaoId = cartaoId; }
    public String getChaveRede() { return chaveRede; }
    public void setChaveRede(String chaveRede) { this.chaveRede = chaveRede; }
    public BigDecimal getValorAutorizado() { return valorAutorizado; }
    public void setValorAutorizado(BigDecimal valorAutorizado) { this.valorAutorizado = valorAutorizado; }
    public BigDecimal getValorCapturado() { return valorCapturado; }
    public void setValorCapturado(BigDecimal valorCapturado) { this.valorCapturado = valorCapturado; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getExpiraEm() { return expiraEm; }
    public void setExpiraEm(LocalDateTime expiraEm) { this.expiraEm = expiraEm; }
    public LocalDateTime getCriadoEm() { return criadoEm; }
    public void setCriadoEm(LocalDateTime criadoEm) { this.criadoEm = criadoEm; }
    public LocalDateTime getAtualizadoEm() { return atualizadoEm; }
    public void setAtualizadoEm(LocalDateTime atualizadoEm) { this.atualizadoEm = atualizadoEm; }
    public Integer getVersao() { return versao; }
    public void setVersao(Integer versao) { this.versao = versao; }

    public BigDecimal restante() {
        return valorAutorizado.subtract(valorCapturado);
    }
}

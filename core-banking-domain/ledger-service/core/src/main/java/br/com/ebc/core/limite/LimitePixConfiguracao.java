// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "limite_pix_configuracao")
public class LimitePixConfiguracao {

    @Id
    @Column(name = "conta_id", nullable = false)
    private Long contaId;

    @Column(name = "limite_diario", nullable = false, precision = 15, scale = 2)
    private BigDecimal limiteDiario;

    @Column(name = "limite_noturno", nullable = false, precision = 15, scale = 2)
    private BigDecimal limiteNoturno;

    @Column(name = "limite_diario_pendente", precision = 15, scale = 2)
    private BigDecimal limiteDiarioPendente;

    @Column(name = "limite_diario_efetivo_em")
    private LocalDateTime limiteDiarioEfetivoEm;

    @Column(name = "limite_noturno_pendente", precision = 15, scale = 2)
    private BigDecimal limiteNoturnoPendente;

    @Column(name = "limite_noturno_efetivo_em")
    private LocalDateTime limiteNoturnoEfetivoEm;

    @Column(name = "atualizado_em", nullable = false)
    private LocalDateTime atualizadoEm;

    public Long getContaId() {
        return contaId;
    }

    public void setContaId(Long contaId) {
        this.contaId = contaId;
    }

    public BigDecimal getLimiteDiario() {
        return limiteDiario;
    }

    public void setLimiteDiario(BigDecimal limiteDiario) {
        this.limiteDiario = limiteDiario;
    }

    public BigDecimal getLimiteNoturno() {
        return limiteNoturno;
    }

    public void setLimiteNoturno(BigDecimal limiteNoturno) {
        this.limiteNoturno = limiteNoturno;
    }

    public BigDecimal getLimiteDiarioPendente() {
        return limiteDiarioPendente;
    }

    public void setLimiteDiarioPendente(BigDecimal limiteDiarioPendente) {
        this.limiteDiarioPendente = limiteDiarioPendente;
    }

    public LocalDateTime getLimiteDiarioEfetivoEm() {
        return limiteDiarioEfetivoEm;
    }

    public void setLimiteDiarioEfetivoEm(LocalDateTime limiteDiarioEfetivoEm) {
        this.limiteDiarioEfetivoEm = limiteDiarioEfetivoEm;
    }

    public BigDecimal getLimiteNoturnoPendente() {
        return limiteNoturnoPendente;
    }

    public void setLimiteNoturnoPendente(BigDecimal limiteNoturnoPendente) {
        this.limiteNoturnoPendente = limiteNoturnoPendente;
    }

    public LocalDateTime getLimiteNoturnoEfetivoEm() {
        return limiteNoturnoEfetivoEm;
    }

    public void setLimiteNoturnoEfetivoEm(LocalDateTime limiteNoturnoEfetivoEm) {
        this.limiteNoturnoEfetivoEm = limiteNoturnoEfetivoEm;
    }

    public LocalDateTime getAtualizadoEm() {
        return atualizadoEm;
    }

    public void setAtualizadoEm(LocalDateTime atualizadoEm) {
        this.atualizadoEm = atualizadoEm;
    }
}

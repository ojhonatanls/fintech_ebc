// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.openfinance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "consentimento_open_finance")
public class ConsentimentoOpenFinance {

    public static final String STATUS_ATIVO = "ATIVO";
    public static final String STATUS_REVOGADO = "REVOGADO";
    public static final String STATUS_EXPIRADO = "EXPIRADO";
    public static final String ESCOPO_CONTAS_BASICO = "ACCOUNTS_BASIC";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "consentimento_id", nullable = false, unique = true)
    private UUID consentimentoId;

    @Column(name = "cliente_id", nullable = false)
    private Long clienteId;

    @Column(name = "instituicao_destino", nullable = false, length = 120)
    private String instituicaoDestino;

    @Column(nullable = false, length = 500)
    private String escopos;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "data_solicitacao", nullable = false)
    private LocalDateTime dataSolicitacao;

    @Column(name = "data_expiracao", nullable = false)
    private LocalDateTime dataExpiracao;

    @Column(name = "data_revogacao")
    private LocalDateTime dataRevogacao;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public UUID getConsentimentoId() {
        return consentimentoId;
    }

    public void setConsentimentoId(UUID consentimentoId) {
        this.consentimentoId = consentimentoId;
    }

    public Long getClienteId() {
        return clienteId;
    }

    public void setClienteId(Long clienteId) {
        this.clienteId = clienteId;
    }

    public String getInstituicaoDestino() {
        return instituicaoDestino;
    }

    public void setInstituicaoDestino(String instituicaoDestino) {
        this.instituicaoDestino = instituicaoDestino;
    }

    public String getEscopos() {
        return escopos;
    }

    public void setEscopos(String escopos) {
        this.escopos = escopos;
    }

    public List<String> listarEscopos() {
        if (escopos == null || escopos.isBlank()) {
            return List.of();
        }
        return Arrays.stream(escopos.split(","))
                .filter(escopo -> !escopo.isBlank())
                .toList();
    }

    public boolean possuiEscopo(EscopoOpenFinance escopo) {
        return escopo != null && listarEscopos().contains(escopo.codigo());
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getDataSolicitacao() {
        return dataSolicitacao;
    }

    public void setDataSolicitacao(LocalDateTime dataSolicitacao) {
        this.dataSolicitacao = dataSolicitacao;
    }

    public LocalDateTime getDataExpiracao() {
        return dataExpiracao;
    }

    public void setDataExpiracao(LocalDateTime dataExpiracao) {
        this.dataExpiracao = dataExpiracao;
    }

    public LocalDateTime getDataRevogacao() {
        return dataRevogacao;
    }

    public void setDataRevogacao(LocalDateTime dataRevogacao) {
        this.dataRevogacao = dataRevogacao;
    }
}

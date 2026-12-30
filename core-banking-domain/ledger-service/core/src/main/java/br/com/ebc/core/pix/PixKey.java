// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "pix_chave")
public class PixKey {

    public static final String STATUS_ATIVA = "ATIVA";
    public static final String STATUS_REMOVIDA = "REMOVIDA";
    public static final String TIPO_CPF = "CPF";
    public static final String TIPO_EMAIL = "EMAIL";
    public static final String TIPO_CELULAR = "CELULAR";
    public static final String TIPO_ALEATORIA = "ALEATORIA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "chave_id", nullable = false, unique = true)
    private UUID chaveId;

    @Column(name = "cliente_id", nullable = false)
    private Long clienteId;

    @Column(name = "conta_id", nullable = false)
    private Long contaId;

    @Column(nullable = false, length = 20)
    private String tipo;

    @Column(name = "chave_valor", nullable = false, length = 255)
    private String valor;

    @Column(name = "dict_owner_id", nullable = false, length = 100)
    private String dictOwnerId;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "criada_em", nullable = false)
    private LocalDateTime criadaEm;

    @Column(name = "removida_em")
    private LocalDateTime removidaEm;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public UUID getChaveId() {
        return chaveId;
    }

    public void setChaveId(UUID chaveId) {
        this.chaveId = chaveId;
    }

    public Long getClienteId() {
        return clienteId;
    }

    public void setClienteId(Long clienteId) {
        this.clienteId = clienteId;
    }

    public Long getContaId() {
        return contaId;
    }

    public void setContaId(Long contaId) {
        this.contaId = contaId;
    }

    public String getTipo() {
        return tipo;
    }

    public void setTipo(String tipo) {
        this.tipo = tipo;
    }

    public String getValor() {
        return valor;
    }

    public void setValor(String valor) {
        this.valor = valor;
    }

    public String getDictOwnerId() {
        return dictOwnerId;
    }

    public void setDictOwnerId(String dictOwnerId) {
        this.dictOwnerId = dictOwnerId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getCriadaEm() {
        return criadaEm;
    }

    public void setCriadaEm(LocalDateTime criadaEm) {
        this.criadaEm = criadaEm;
    }

    public LocalDateTime getRemovidaEm() {
        return removidaEm;
    }

    public void setRemovidaEm(LocalDateTime removidaEm) {
        this.removidaEm = removidaEm;
    }

    public PixKeyResponse toResponse() {
        return new PixKeyResponse(chaveId, tipo, valor, contaId, status, criadaEm, removidaEm);
    }
}

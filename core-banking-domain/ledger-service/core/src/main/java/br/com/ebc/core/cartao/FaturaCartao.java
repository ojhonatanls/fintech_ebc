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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "fatura_cartao")
public class FaturaCartao {

    public static final String STATUS_ABERTA = "ABERTA";
    public static final String STATUS_PARCIAL = "PARCIAL";
    public static final String STATUS_PAGA = "PAGA";
    public static final String STATUS_CONSOLIDADA = "CONSOLIDADA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "fatura_id", nullable = false, unique = true)
    private UUID faturaId;

    @Column(name = "cartao_id", nullable = false)
    private Long cartaoId;

    @Column(name = "periodo_inicio", nullable = false)
    private LocalDate periodoInicio;

    @Column(name = "periodo_fim", nullable = false)
    private LocalDate periodoFim;

    @Column(name = "data_vencimento", nullable = false)
    private LocalDate dataVencimento;

    @Column(name = "valor_total", nullable = false)
    private BigDecimal valorTotal;

    @Column(name = "valor_pago", nullable = false)
    private BigDecimal valorPago;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "fechada_em", nullable = false)
    private LocalDateTime fechadaEm;

    @Column(name = "paga_em")
    private LocalDateTime pagaEm;

    @Column(name = "pagamento_minimo", nullable = false)
    private BigDecimal pagamentoMinimo;

    @Column(name = "saldo_rotativo", nullable = false)
    private BigDecimal saldoRotativo;

    @Column(name = "juros_rotativo", nullable = false)
    private BigDecimal jurosRotativo;

    @Column(name = "saldo_proxima_fatura", nullable = false)
    private BigDecimal saldoProximaFatura;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public UUID getFaturaId() { return faturaId; }
    public void setFaturaId(UUID faturaId) { this.faturaId = faturaId; }
    public Long getCartaoId() { return cartaoId; }
    public void setCartaoId(Long cartaoId) { this.cartaoId = cartaoId; }
    public LocalDate getPeriodoInicio() { return periodoInicio; }
    public void setPeriodoInicio(LocalDate periodoInicio) { this.periodoInicio = periodoInicio; }
    public LocalDate getPeriodoFim() { return periodoFim; }
    public void setPeriodoFim(LocalDate periodoFim) { this.periodoFim = periodoFim; }
    public LocalDate getDataVencimento() { return dataVencimento; }
    public void setDataVencimento(LocalDate dataVencimento) { this.dataVencimento = dataVencimento; }
    public BigDecimal getValorTotal() { return valorTotal; }
    public void setValorTotal(BigDecimal valorTotal) { this.valorTotal = valorTotal; }
    public BigDecimal getValorPago() { return valorPago; }
    public void setValorPago(BigDecimal valorPago) { this.valorPago = valorPago; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getFechadaEm() { return fechadaEm; }
    public void setFechadaEm(LocalDateTime fechadaEm) { this.fechadaEm = fechadaEm; }
    public LocalDateTime getPagaEm() { return pagaEm; }
    public void setPagaEm(LocalDateTime pagaEm) { this.pagaEm = pagaEm; }
    public BigDecimal getPagamentoMinimo() { return pagamentoMinimo; }
    public void setPagamentoMinimo(BigDecimal pagamentoMinimo) { this.pagamentoMinimo = pagamentoMinimo; }
    public BigDecimal getSaldoRotativo() { return saldoRotativo; }
    public void setSaldoRotativo(BigDecimal saldoRotativo) { this.saldoRotativo = saldoRotativo; }
    public BigDecimal getJurosRotativo() { return jurosRotativo; }
    public void setJurosRotativo(BigDecimal jurosRotativo) { this.jurosRotativo = jurosRotativo; }
    public BigDecimal getSaldoProximaFatura() { return saldoProximaFatura; }
    public void setSaldoProximaFatura(BigDecimal saldoProximaFatura) { this.saldoProximaFatura = saldoProximaFatura; }
}

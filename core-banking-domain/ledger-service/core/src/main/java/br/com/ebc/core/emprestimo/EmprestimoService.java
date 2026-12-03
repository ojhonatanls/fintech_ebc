package br.com.ebc.core.emprestimo;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.dto.EmprestimoRequest;
import br.com.ebc.core.util.DateUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Serviço de Concessão de Empréstimos Pessoais.
 * Implementa tabela Price, análise de score simulada e gestão de parcelas.
 */
@Service
public class EmprestimoService {

    @Autowired
    private EmprestimoRepository emprestimoRepository;

    @Autowired
    private ParcelaRepository parcelaRepository;

    @Autowired
    private ContaRepository contaRepository;

    @Transactional
    public Emprestimo solicitar(EmprestimoRequest request) {
        Conta conta = contaRepository.findById(request.getContaId()).orElseThrow();
        
        Emprestimo emp = new Emprestimo();
        emp.setClienteId(conta.getClienteId());
        emp.setContaId(request.getContaId());
        emp.setValorSolicitado(request.getValor());
        emp.setParcelas(request.getParcelas());
        emp.setStatus("ANALISE");
        emp.setDataSolicitacao(DateUtil.now());
        
        // Simulação de Score de Crédito Interno
        double score = Math.random(); 
        BigDecimal taxaJuros;

        if (score > 0.8) {
            taxaJuros = new BigDecimal("0.015"); // 1.5% a.m para bons pagadores
            emp.setStatus("APROVADO");
        } else if (score > 0.5) {
            taxaJuros = new BigDecimal("0.035"); // 3.5% a.m risco médio
            emp.setStatus("APROVADO");
        } else {
            emp.setStatus("REJEITADO");
            taxaJuros = BigDecimal.ZERO;
        }

        if ("APROVADO".equals(emp.getStatus())) {
            emp.setDataAprovacao(DateUtil.now());
            emp.setValorAprovado(request.getValor());
            emp.setTaxaJuros(taxaJuros);
            
            gerarParcelasPrice(emp, request.getValor(), request.getParcelas(), taxaJuros);
            
            // Credita na conta
            conta.setSaldo(conta.getSaldo() + request.getValor().doubleValue());
            contaRepository.save(conta);
        }
        
        return emprestimoRepository.save(emp);
    }

    /**
     * Gera parcelas usando o Sistema de Amortização Price (parcelas fixas).
     * Fórmula: PMT = PV * [ i(1+i)^n ] / [ (1+i)^n - 1 ]
     */
    private void gerarParcelasPrice(Emprestimo emp, BigDecimal valor, int qtdParcelas, BigDecimal taxa) {
        List<Parcela> parcelas = new ArrayList<>();
        
        // Cálculo em double para potência, depois converte para BigDecimal para precisão monetária
        double i = taxa.doubleValue();
        double pv = valor.doubleValue();
        double numerator = i * Math.pow(1 + i, qtdParcelas);
        double denominator = Math.pow(1 + i, qtdParcelas) - 1;
        double pmtDouble = pv * (numerator / denominator);
        
        BigDecimal valorParcela = BigDecimal.valueOf(pmtDouble).setScale(2, RoundingMode.HALF_UP);
        LocalDate vencimento = LocalDate.now().plusMonths(1);
        
        for (int j = 1; j <= qtdParcelas; j++) {
            Parcela p = new Parcela();
            p.setEmprestimoId(emp.getId());
            p.setNumeroParcela(j);
            p.setValor(valorParcela);
            p.setDataVencimento(vencimento);
            p.setStatus("PENDENTE");
            parcelas.add(p);
            vencimento = vencimento.plusMonths(1);
        }
        
        parcelaRepository.saveAll(parcelas);
    }
}

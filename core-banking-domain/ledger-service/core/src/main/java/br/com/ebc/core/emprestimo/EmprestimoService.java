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
        
        // Simulacao de aprovacao automatica baseada em valor baixo
        if (request.getValor().compareTo(new BigDecimal("5000")) <= 0) {
            emp.setStatus("APROVADO");
            emp.setDataAprovacao(DateUtil.now());
            emp.setValorAprovado(request.getValor());
            emp.setTaxaJuros(new BigDecimal("0.05")); // 5% ao mes
            
            gerarParcelas(emp, request.getValor(), request.getParcelas());
            
            // Credita na conta
            conta.setSaldo(conta.getSaldo() + request.getValor().doubleValue());
            contaRepository.save(conta);
        } else {
            emp.setStatus("REJEITADO");
        }
        
        return emprestimoRepository.save(emp);
    }

    private void gerarParcelas(Emprestimo emp, BigDecimal valor, int qtdParcelas) {
        List<Parcela> parcelas = new ArrayList<>();
        BigDecimal taxa = emp.getTaxaJuros();
        
        // Calculo de juros compostos manual (Price simplificado)
        // PMT = PV * (i * (1+i)^n) / ((1+i)^n - 1)
        double i = taxa.doubleValue();
        double pv = valor.doubleValue();
        double pmt = pv * (i * Math.pow(1 + i, qtdParcelas)) / (Math.pow(1 + i, qtdParcelas) - 1);
        
        BigDecimal valorParcela = BigDecimal.valueOf(pmt).setScale(2, RoundingMode.HALF_UP);
        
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

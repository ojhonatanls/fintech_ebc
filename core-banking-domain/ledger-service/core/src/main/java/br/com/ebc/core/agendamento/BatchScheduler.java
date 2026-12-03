package br.com.ebc.core.agendamento;

import br.com.ebc.core.investimento.PosicaoInvestimento;
import br.com.ebc.core.investimento.PosicaoRepository;
import br.com.ebc.core.bolsa.BolsaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
public class BatchScheduler {

    @Autowired
    private PosicaoRepository posicaoRepository;

    @Autowired
    private BolsaService bolsaService;

    // Roda a cada 1 minuto para simular update de mercado (pesado)
    @Scheduled(fixedRate = 60000)
    @Transactional
    public void atualizarCotacoesCarteiras() {
        System.out.println("Iniciando batch de atualizacao de cotacoes...");
        List<PosicaoInvestimento> posicoes = posicaoRepository.findAll();
        
        for (PosicaoInvestimento p : posicoes) {
            // Busca ativo para pegar o codigo (gambiarra de N+1 query)
            // Em prod isso mataria o banco
            String codigo = posicaoRepository.findById(p.getId()).get().getAtivoId().toString(); 
            // Nota: acima é intencionalmente ineficiente para simular dívida técnica
            
            BigDecimal novaCotacao = bolsaService.obterCotacao("EBC11"); // Simplificado
            p.setValorAtual(novaCotacao.multiply(BigDecimal.valueOf(p.getQuantidade())));
            posicaoRepository.save(p);
        }
        System.out.println("Batch finalizado.");
    }
}

package br.com.ebc.core.investimento;

import br.com.ebc.core.bolsa.BolsaService;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class InvestimentoService {

    @Autowired
    private AtivoRepository ativoRepository;

    @Autowired
    private CarteiraRepository carteiraRepository;

    @Autowired
    private PosicaoRepository posicaoRepository;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private BolsaService bolsaService;

    @Transactional
    public void comprarAtivo(Long clienteId, String codigoAtivo, int quantidade) {
        Ativo ativo = ativoRepository.findByCodigo(codigoAtivo);
        if (ativo == null || !ativo.getStatus().equals("ATIVO")) {
            throw new RuntimeException("Ativo indisponivel");
        }

        BigDecimal precoUnitario = bolsaService.obterCotacao(codigoAtivo);
        BigDecimal custoTotal = precoUnitario.multiply(BigDecimal.valueOf(quantidade));

        Conta conta = contaRepository.findByClienteId(clienteId).get(0); // Pega a primeira conta
        if (conta.getSaldo() < custoTotal.doubleValue()) {
            throw new RuntimeException("Saldo insuficiente para investimento");
        }

        // Debita da conta
        conta.setSaldo(conta.getSaldo() - custoTotal.doubleValue());
        contaRepository.save(conta);

        // Atualiza ou cria carteira
        Carteira carteira = carteiraRepository.findByClienteId(clienteId);
        if (carteira == null) {
            carteira = new Carteira();
            carteira.setClienteId(clienteId);
            carteira.setSaldoTotal(BigDecimal.ZERO);
        }
        
        // Adiciona posição
        PosicaoInvestimento posicao = new PosicaoInvestimento();
        posicao.setCarteiraId(carteira.getId());
        posicao.setAtivoId(ativo.getId());
        posicao.setQuantidade(quantidade);
        posicao.setPrecoMedio(precoUnitario);
        posicao.setValorAtual(custoTotal);
        posicao.setDataCompra(LocalDateTime.now());
        
        posicaoRepository.save(posicao);
        
        // Atualiza saldo total da carteira (simplificado)
        carteira.setSaldoTotal(carteira.getSaldoTotal().add(custoTotal));
        carteiraRepository.save(carteira);
    }

    public List<PosicaoInvestimento> extratoCarteira(Long clienteId) {
        Carteira carteira = carteiraRepository.findByClienteId(clienteId);
        if (carteira == null) return List.of();
        return posicaoRepository.findByCarteiraId(carteira.getId());
    }
}

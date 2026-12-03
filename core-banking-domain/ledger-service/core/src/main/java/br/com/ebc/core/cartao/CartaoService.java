package br.com.ebc.core.cartao;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.dto.CompraRequest;
import br.com.ebc.core.gateway.GatewayPagamentoService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Random;

@Service
public class CartaoService {

    @Autowired
    private CartaoRepository cartaoRepository;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private GatewayPagamentoService gateway;

    public List<Cartao> listarPorCliente(Long clienteId) {
        return cartaoRepository.findByClienteId(clienteId);
    }

    @Transactional
    public Transacao realizarCompra(CompraRequest request) {
        Cartao cartao = cartaoRepository.findByNumero(request.getNumeroCartao());
        
        if (cartao == null) throw new RuntimeException("Cartao nao encontrado");
        if (!cartao.getStatus().equals("ATIVO")) throw new RuntimeException("Cartao bloqueado");
        if (!cartao.getCvv().equals(request.getCvv())) throw new RuntimeException("CVV invalido");

        if (cartao.getTipo().equals("CREDITO")) {
            BigDecimal limiteDisponivel = cartao.getLimite().subtract(cartao.getSaldoDevedor());
            if (limiteDisponivel.compareTo(request.getValor()) < 0) {
                throw new RuntimeException("Limite insuficiente. Disponivel: " + limiteDisponivel);
            }
            cartao.setSaldoDevedor(cartao.getSaldoDevedor().add(request.getValor()));
        } else {
            Conta conta = contaRepository.findById(cartao.getContaId()).orElseThrow();
            if (conta.getSaldo() < request.getValor().doubleValue()) {
                throw new RuntimeException("Saldo insuficiente na conta corrente");
            }
            conta.setSaldo(conta.getSaldo() - request.getValor().doubleValue());
            contaRepository.save(conta);
        }

        boolean autorizado = gateway.autorizarCompra(request.getNumeroCartao(), request.getCvv(), request.getValor());
        if (!autorizado) throw new RuntimeException("Transacao recusada pela adquirente");

        Transacao t = new Transacao();
        t.setContaOrigemId(cartao.getContaId());
        t.setValor(request.getValor());
        t.setTipo("COMPRA_CARTAO_" + cartao.getTipo());
        t.setStatus("CONCLUIDA");
        t.setDescricao(request.getDescricao());
        t.setCriadoEm(LocalDateTime.now());
        t.setNossoNumero(String.valueOf(System.currentTimeMillis()));

        cartaoRepository.save(cartao);
        return transacaoRepository.save(t);
    }

    @Transactional
    public void fecharFatura(Long cartaoId) {
        Cartao cartao = cartaoRepository.findById(cartaoId).orElseThrow();
        if (cartao.getSaldoDevedor().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal juros = cartao.getSaldoDevedor().multiply(new BigDecimal("0.05"));
            cartao.setSaldoDevedor(cartao.getSaldoDevedor().add(juros));
        }
        cartao.setSaldoDevedor(BigDecimal.ZERO);
        cartaoRepository.save(cartao);
    }

    @Transactional
    public Cartao solicitarCartao(Long clienteId, Long contaId, String tipo) {
        Cartao c = new Cartao();
        c.setClienteId(clienteId);
        c.setContaId(contaId);
        c.setNumero(generateCardNumber());
        c.setCvv(String.valueOf(new Random().nextInt(900) + 100));
        c.setValidade("12/30");
        c.setTitular("CLIENTE EBC");
        c.setLimite(tipo.equals("GOLD") ? new BigDecimal("10000") : new BigDecimal("5000"));
        c.setSaldoDevedor(BigDecimal.ZERO);
        c.setStatus("BLOQUEADO");
        c.setTipo(tipo);
        c.setCriadoEm(LocalDateTime.now());
        return cartaoRepository.save(c);
    }

    private String generateCardNumber() {
        StringBuilder sb = new StringBuilder("4000");
        Random r = new Random();
        for(int i=0; i<12; i++) sb.append(r.nextInt(10));
        return sb.toString();
    }
}

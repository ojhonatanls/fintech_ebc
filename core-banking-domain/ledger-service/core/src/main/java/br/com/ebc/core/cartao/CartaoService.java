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
        
        if (cartao == null) {
            throw new RuntimeException("Cartao nao encontrado");
        }

        if (!cartao.getStatus().equals("ATIVO")) {
            throw new RuntimeException("Cartao bloqueado ou inativo");
        }

        if (!cartao.getCvv().equals(request.getCvv())) {
            throw new RuntimeException("CVV invalido");
        }

        // Verifica limite
        if (cartao.getTipo().equals("CREDITO")) {
            BigDecimal disponivel = cartao.getLimite().subtract(cartao.getSaldoDevedor());
            if (disponivel.compareTo(request.getValor()) < 0) {
                throw new RuntimeException("Limite insuficiente");
            }
            
            // Atualiza dívida do cartão
            cartao.setSaldoDevedor(cartao.getSaldoDevedor().add(request.getValor()));
            cartaoRepository.save(cartao);
        } else {
            // Débito: saca da conta
            Conta conta = contaRepository.findById(cartao.getContaId()).orElseThrow();
            if (conta.getSaldo() < request.getValor().doubleValue()) {
                throw new RuntimeException("Saldo insuficiente na conta");
            }
            conta.setSaldo(conta.getSaldo() - request.getValor().doubleValue());
            contaRepository.save(conta);
        }

        // Chama gateway externo
        boolean autorizado = gateway.autorizarCompra(request.getNumeroCartao(), request.getCvv(), request.getValor());

        if (!autorizado) {
            throw new RuntimeException("Transacao recusada pela adquirente");
        }

        // Registra transação
        Transacao t = new Transacao();
        t.setContaOrigemId(cartao.getContaId()); // Simplificação: origem é a conta do cartão
        t.setContaDestinoId(null); // Compra externa não tem conta destino interna
        t.setValor(request.getValor());
        t.setTipo("COMPRA_CARTAO");
        t.setStatus("CONCLUIDA");
        t.setDescricao(request.getDescricao());
        t.setCriadoEm(LocalDateTime.now());

        return transacaoRepository.save(t);
    }
}

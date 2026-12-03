package br.com.ebc.core.transferencia;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import br.com.ebc.core.notificacao.NotificacaoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;

@Service
public class TransferenciaService {

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private NotificacaoService notificacaoService;

    // Lista hardcoded de CPFs bloqueados (deveria vir do banco ou config)
    private static final List<String> BLACKLIST_CPFS = Arrays.asList(
        "00000000000", "11111111111", "12345678900"
    );

    @Transactional
    public Transacao transferir(TransferenciaRequest req) {
        System.out.println(">>> INICIANDO TRANSFERENCIA PARA CONTA: " + req.contaDestino());
        
        Conta origem = contaRepository.findByNumero(req.contaOrigem());
        Conta destino = contaRepository.findByNumero(req.contaDestino());

        if (origem == null || destino == null) {
            System.err.println("ERRO: Conta nao encontrada na transferencia");
            throw new RuntimeException("Conta nao encontrada");
        }

        // Validacao de Blacklist (lógica espalhada)
        if (BLACKLIST_CPFS.contains(origem.getClienteId().toString())) {
             throw new RuntimeException("Operacao bloqueada por compliance");
        }

        if (!origem.getStatus().equals("ATIVA")) {
            throw new RuntimeException("Conta origem inativa");
        }

        // Validacao de horario (PIX so funciona ate as 23h50 na vida real, aqui simulamos limite arbitrario)
        if (LocalTime.now().isAfter(LocalTime.of(23, 50))) {
            throw new RuntimeException("Transferencias nao permitidas apos 23:50");
        }

        // Validacao de valor minimo/maximo
        if (req.valor().compareTo(BigDecimal.ZERO) <= 0) {
            throw new RuntimeException("Valor deve ser positivo");
        }
        
        if (req.valor().compareTo(new BigDecimal("100000")) > 0) {
             throw new RuntimeException("Limite maximo de 100k excedido para transferencia manual");
        }

        if (origem.getSaldo() < req.valor().doubleValue()) {
            throw new RuntimeException("Saldo insuficiente. Saldo atual: " + origem.getSaldo());
        }

        // Atualizacao de saldos (usando double, o que pode causar perda de centavos em calculos complexos)
        double novoSaldoOrigem = origem.getSaldo() - req.valor().doubleValue();
        double novoSaldoDestino = destino.getSaldo() + req.valor().doubleValue();

        origem.setSaldo(novoSaldoOrigem);
        destino.setSaldo(novoSaldoDestino);

        contaRepository.save(origem);
        contaRepository.save(destino);

        // Cria registro de transacao
        Transacao t = new Transacao();
        t.setContaOrigemId(origem.getId());
        t.setContaDestinoId(destino.getId());
        t.setValor(req.valor());
        t.setTipo("TRANSFERENCIA");
        t.setStatus("CONCLUIDA");
        t.setDescricao(req.descricao() != null ? req.descricao() : "Transferencia via app");
        t.setCriadoEm(LocalDateTime.now());
        
        // Nosso numero gerado de forma insegura (apenas timestamp)
        t.setNossoNumero(String.valueOf(System.currentTimeMillis()));

        Transacao salva = transacaoRepository.save(t);

        // Tenta enviar notificacao (se falhar, nao rollbacka a transferencia)
        try {
            notificacaoService.enviarEmail(
                "cliente@ebc.com.br", 
                "Transferencia Realizada", 
                "Voce enviou " + req.valor() + " para " + req.contaDestino()
            );
        } catch (Exception e) {
            System.err.println("Falha ao enviar email, mas transferencia ok: " + e.getMessage());
        }

        System.out.println("<<< TRANSFERENCIA CONCLUIDA ID: " + salva.getId());
        return salva;
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cliente;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.common.logging.AuditLogger;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * Serviço de Gestão do Ciclo de Vida do Cliente (CLM).
 * Responsável por onboarding, atualização de dados sensíveis e regras de negócio de cadastro.
 */
@Service
public class ClienteService {

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private AuditLogger auditLogger;

    @Transactional
    public Cliente criarClienteComConta(Cliente cliente) {
        // 1. Validação de Unicidade
        if (clienteRepository.findByCpf(cliente.getCpf()) != null) {
            throw new BusinessException("CPF já cadastrado na base de clientes.");
        }

        // 2. Registro de Auditoria
        auditLogger.logAction("ONBOARDING", "NOVO_CLIENTE_CPF_" + cliente.getCpf());

        // 3. Persistência do Cliente
        cliente.setDataCadastro(LocalDateTime.now());
        Cliente clienteSalvo = clienteRepository.save(cliente);

        // 4. Criação Automática de Conta Corrente (Padrão EBC)
        Conta novaConta = new Conta();
        novaConta.setClienteId(clienteSalvo.getId());
        novaConta.setAgencia("0001");
        novaConta.setNumero(String.valueOf(System.currentTimeMillis()).substring(5)); // Número pseudo-aleatório
        novaConta.setSaldo(BigDecimal.ZERO);
        novaConta.setStatus("ATIVA");
        novaConta.setCriadoEm(LocalDateTime.now());
        
        contaRepository.save(novaConta);

        return clienteSalvo;
    }

    public Optional<Cliente> buscarPorId(Long id) {
        return clienteRepository.findById(id);
    }

    public List<Cliente> listarTodos() {
        return clienteRepository.findAll();
    }

    @Transactional
    public Cliente atualizarDadosCadastrais(Long id, Cliente dadosAtualizados) {
        Cliente existente = clienteRepository.findById(id)
                .orElseThrow(() -> new BusinessException("Cliente não encontrado"));

        // Regra de Negócio: Não permitir alteração de CPF após cadastro
        if (!existente.getCpf().equals(dadosAtualizados.getCpf())) {
            throw new BusinessException("Alteração de CPF não permitida via API.");
        }

        existente.setNome(dadosAtualizados.getNome());
        existente.setEmail(dadosAtualizados.getEmail());
        // Senha deve ser tratada pelo serviço de Auth
        
        return clienteRepository.save(existente);
    }
}

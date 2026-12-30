// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.util.CpfUtil;
import br.com.ebc.pix.engine.PixKeyLookup;
import br.com.ebc.pix.keys.PixKeyManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class PixKeyService implements PixKeyLookup {

    private static final long LIMITE_CHAVES_POR_CONTA = 5;

    private final PixKeyRepository pixKeyRepository;
    private final ClienteRepository clienteRepository;
    private final ContaRepository contaRepository;
    private final PixKeyManager pixKeyManager;

    public PixKeyService(
            PixKeyRepository pixKeyRepository,
            ClienteRepository clienteRepository,
            ContaRepository contaRepository,
            PixKeyManager pixKeyManager) {
        this.pixKeyRepository = pixKeyRepository;
        this.clienteRepository = clienteRepository;
        this.contaRepository = contaRepository;
        this.pixKeyManager = pixKeyManager;
    }

    @Transactional
    public PixKeyResponse registrar(String email, PixKeyRequest request) {
        Cliente titular = localizarTitular(email);
        if (request == null) {
            throw new BusinessException("Dados da chave PIX sao obrigatorios");
        }
        if (request.contaId() == null) {
            throw new BusinessException("Conta de destino obrigatoria");
        }

        Conta conta = contaRepository.findById(request.contaId())
                .filter(c -> titular.getId().equals(c.getClienteId()))
                .filter(c -> "ATIVA".equals(c.getStatus()))
                .orElseThrow(() -> new BusinessException("Conta ativa do titular nao encontrada"));

        if (pixKeyRepository.countByContaIdAndStatus(conta.getId(), PixKey.STATUS_ATIVA)
                >= LIMITE_CHAVES_POR_CONTA) {
            throw new BusinessException("Limite de chaves PIX ativas por conta atingido");
        }

        String tipo = normalizarTipo(request.tipo());
        String valor = normalizarValor(tipo, request.valor());
        if (pixKeyRepository.existsByValorAndStatus(valor, PixKey.STATUS_ATIVA)) {
            throw new BusinessException("Chave PIX ja cadastrada no DICT");
        }

        String dictOwnerId = pixKeyManager.registerKey(tipo, valor, conta.getId());
        PixKey chave = new PixKey();
        chave.setChaveId(UUID.randomUUID());
        chave.setClienteId(titular.getId());
        chave.setContaId(conta.getId());
        chave.setTipo(tipo);
        chave.setValor(valor);
        chave.setDictOwnerId(dictOwnerId);
        chave.setStatus(PixKey.STATUS_ATIVA);
        chave.setCriadaEm(LocalDateTime.now());
        return pixKeyRepository.save(chave).toResponse();
    }

    @Transactional(readOnly = true)
    public List<PixKeyResponse> listar(String email, boolean somenteAtivas) {
        Cliente titular = localizarTitular(email);
        List<PixKey> chaves = somenteAtivas
                ? pixKeyRepository.findByClienteIdAndStatusOrderByCriadaEmDesc(
                        titular.getId(), PixKey.STATUS_ATIVA)
                : pixKeyRepository.findByClienteIdOrderByCriadaEmDesc(titular.getId());
        return chaves.stream().map(PixKey::toResponse).toList();
    }

    @Transactional
    public void remover(String email, UUID chaveId) {
        Cliente titular = localizarTitular(email);
        PixKey chave = pixKeyRepository.findByClienteIdAndChaveId(titular.getId(), chaveId)
                .orElseThrow(() -> new BusinessException("Chave PIX nao encontrada"));
        if (!PixKey.STATUS_ATIVA.equals(chave.getStatus())) {
            throw new BusinessException("Chave PIX nao esta ativa");
        }

        pixKeyManager.removeKey(chave.getTipo(), chave.getValor(), chave.getContaId());
        chave.setStatus(PixKey.STATUS_REMOVIDA);
        chave.setRemovidaEm(LocalDateTime.now());
        pixKeyRepository.save(chave);
    }

    @Transactional(readOnly = true)
    public Conta resolverContaDestino(String chavePix) {
        PixKey chave = localizarChaveAtiva(chavePix, true)
                .orElseThrow(() -> new BusinessException("Chave PIX nao encontrada no DICT"));
        return contaRepository.findById(chave.getContaId())
                .filter(conta -> "ATIVA".equals(conta.getStatus()))
                .orElseThrow(() -> new BusinessException("Conta vinculada a chave PIX indisponivel"));
    }

    @Override
    @Transactional(readOnly = true)
    public String buscarTitularDaChave(String chavePix) {
        return localizarChaveAtiva(chavePix, false)
                .map(PixKey::getDictOwnerId)
                .orElseThrow(() -> new BusinessException("Chave PIX nao encontrada no DICT"));
    }

    private Optional<PixKey> localizarChaveAtiva(String chavePix, boolean bloquear) {
        if (chavePix == null || chavePix.isBlank()) {
            return Optional.empty();
        }
        String informada = chavePix.trim();
        Optional<PixKey> chave = buscarChaveAtiva(informada.toLowerCase(Locale.ROOT), bloquear);
        String digitos = informada.replaceAll("\\D", "");
        if (chave.isEmpty() && digitos.matches("\\d{11}")) {
            chave = buscarChaveAtiva(digitos, bloquear);
        }
        if (chave.isEmpty() && digitos.matches("55[1-9]{2}9\\d{8}")) {
            chave = buscarChaveAtiva("+" + digitos, bloquear);
        }
        if (chave.isEmpty() && digitos.matches("[1-9]{2}9\\d{8}")) {
            chave = buscarChaveAtiva("+55" + digitos, bloquear);
        }
        return chave;
    }

    private Optional<PixKey> buscarChaveAtiva(String valor, boolean bloquear) {
        return bloquear
                ? pixKeyRepository.findByValorAndStatusForUpdate(valor, PixKey.STATUS_ATIVA)
                : pixKeyRepository.findByValorAndStatus(valor, PixKey.STATUS_ATIVA);
    }

    private Cliente localizarTitular(String email) {
        if (email == null || email.isBlank()) {
            throw new BusinessException("Titular autenticado nao identificado");
        }
        List<Cliente> clientes = clienteRepository.findByEmailIgnoreCase(email.trim());
        if (clientes.size() != 1) {
            throw new BusinessException("Cadastro do titular nao encontrado");
        }
        return clientes.get(0);
    }

    private String normalizarTipo(String tipo) {
        if (tipo == null) {
            throw new BusinessException("Tipo da chave PIX obrigatorio");
        }
        String normalizado = tipo.trim().toUpperCase(Locale.ROOT);
        if (!List.of(PixKey.TIPO_CPF, PixKey.TIPO_EMAIL, PixKey.TIPO_CELULAR, PixKey.TIPO_ALEATORIA)
                .contains(normalizado)) {
            throw new BusinessException("Tipo de chave PIX invalido");
        }
        return normalizado;
    }

    private String normalizarValor(String tipo, String valor) {
        if (PixKey.TIPO_ALEATORIA.equals(tipo)) {
            return UUID.randomUUID().toString();
        }
        if (valor == null || valor.isBlank()) {
            throw new BusinessException("Valor da chave PIX obrigatorio");
        }

        String informado = valor.trim();
        return switch (tipo) {
            case PixKey.TIPO_CPF -> normalizarCpf(informado);
            case PixKey.TIPO_EMAIL -> normalizarEmail(informado);
            case PixKey.TIPO_CELULAR -> normalizarCelular(informado);
            default -> throw new BusinessException("Tipo de chave PIX invalido");
        };
    }

    private String normalizarCpf(String cpfInformado) {
        String cpf = cpfInformado.replaceAll("\\D", "");
        if (!CpfUtil.isValid(cpf) || cpf.matches("(\\d)\\1{10}") || !cpfValido(cpf)) {
            throw new BusinessException("CPF da chave PIX invalido");
        }
        return cpf;
    }

    private String normalizarEmail(String emailInformado) {
        String email = emailInformado.toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new BusinessException("Email da chave PIX invalido");
        }
        return email;
    }

    private String normalizarCelular(String celularInformado) {
        String digitos = celularInformado.replaceAll("\\D", "");
        if (digitos.startsWith("55") && digitos.length() == 13) {
            digitos = digitos.substring(2);
        }
        if (!digitos.matches("[1-9]{2}9\\d{8}")) {
            throw new BusinessException("Celular da chave PIX invalido");
        }
        return "+55" + digitos;
    }

    private boolean cpfValido(String cpf) {
        int primeiro = calcularDigitoCpf(cpf, 9);
        int segundo = calcularDigitoCpf(cpf, 10);
        return primeiro == Character.digit(cpf.charAt(9), 10)
                && segundo == Character.digit(cpf.charAt(10), 10);
    }

    private int calcularDigitoCpf(String cpf, int quantidadeDigitos) {
        int soma = 0;
        for (int i = 0; i < quantidadeDigitos; i++) {
            soma += Character.digit(cpf.charAt(i), 10) * (quantidadeDigitos + 1 - i);
        }
        int resto = soma % 11;
        return resto < 2 ? 0 : 11 - resto;
    }
}

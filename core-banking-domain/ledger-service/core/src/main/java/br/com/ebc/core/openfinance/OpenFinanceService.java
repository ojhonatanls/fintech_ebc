// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.openfinance;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class OpenFinanceService {

    private static final long VIGENCIA_CONSENTIMENTO_DIAS = 90;

    private final ConsentimentoOpenFinanceRepository consentimentoRepository;
    private final ClienteRepository clienteRepository;

    public OpenFinanceService(
            ConsentimentoOpenFinanceRepository consentimentoRepository,
            ClienteRepository clienteRepository) {
        this.consentimentoRepository = consentimentoRepository;
        this.clienteRepository = clienteRepository;
    }

    @Transactional
    public ConsentimentoOpenFinance criarConsentimento(Long clienteId, String email, String instituicaoDestino) {
        return criarConsentimento(
                clienteId,
                email,
                instituicaoDestino,
                List.of(ConsentimentoOpenFinance.ESCOPO_CONTAS_BASICO));
    }

    @Transactional
    public ConsentimentoOpenFinance criarConsentimento(
            Long clienteId,
            String email,
            String instituicaoDestino,
            List<String> escoposSolicitados) {
        validarTitular(clienteId, email);

        if (instituicaoDestino == null || instituicaoDestino.isBlank()) {
            throw new BusinessException("Instituicao de destino obrigatoria");
        }

        String instituicaoNormalizada = instituicaoDestino.trim();
        if (instituicaoNormalizada.length() > 120) {
            throw new BusinessException("Instituicao de destino excede o limite permitido");
        }
        List<EscopoOpenFinance> escopos = EscopoOpenFinance.normalizar(escoposSolicitados);
        String escoposPersistidos = escopos.stream()
                .map(EscopoOpenFinance::codigo)
                .collect(Collectors.joining(","));
        if (escoposPersistidos.length() > 500) {
            throw new BusinessException("Escopos Open Finance excedem o limite permitido");
        }

        LocalDateTime agora = LocalDateTime.now();
        List<ConsentimentoOpenFinance> vencidos = consentimentoRepository
                .findByClienteIdAndInstituicaoDestinoAndStatusAndDataExpiracaoLessThanEqual(
                        clienteId, instituicaoNormalizada, ConsentimentoOpenFinance.STATUS_ATIVO, agora);
        expirar(vencidos);

        if (consentimentoRepository.existsByClienteIdAndInstituicaoDestinoAndStatus(
                clienteId, instituicaoNormalizada, ConsentimentoOpenFinance.STATUS_ATIVO)) {
            throw new BusinessException("Ja existe consentimento ativo para esta instituicao");
        }

        ConsentimentoOpenFinance consentimento = new ConsentimentoOpenFinance();
        consentimento.setConsentimentoId(UUID.randomUUID());
        consentimento.setClienteId(clienteId);
        consentimento.setInstituicaoDestino(instituicaoNormalizada);
        consentimento.setEscopos(escoposPersistidos);
        consentimento.setStatus(ConsentimentoOpenFinance.STATUS_ATIVO);
        consentimento.setDataSolicitacao(agora);
        consentimento.setDataExpiracao(agora.plusDays(VIGENCIA_CONSENTIMENTO_DIAS));
        return consentimentoRepository.save(consentimento);
    }

    public ConsentimentoOpenFinance autorizarAcesso(
            Long clienteId,
            String email,
            UUID consentimentoId,
            String escopoSolicitado) {
        validarTitular(clienteId, email);
        EscopoOpenFinance escopo = EscopoOpenFinance.interpretar(escopoSolicitado);
        ConsentimentoOpenFinance consentimento = consentimentoRepository
                .findByClienteIdAndConsentimentoId(clienteId, consentimentoId)
                .orElseThrow(() -> new BusinessException("Consentimento nao encontrado"));

        if (!ConsentimentoOpenFinance.STATUS_ATIVO.equals(consentimento.getStatus())) {
            throw new BusinessException("Consentimento nao esta ativo");
        }

        LocalDateTime agora = LocalDateTime.now();
        if (!consentimento.getDataExpiracao().isAfter(agora)) {
            consentimento.setStatus(ConsentimentoOpenFinance.STATUS_EXPIRADO);
            consentimentoRepository.save(consentimento);
            throw new BusinessException("Consentimento expirado");
        }

        if (!consentimento.possuiEscopo(escopo)) {
            throw new BusinessException("Consentimento nao autoriza o escopo solicitado");
        }
        return consentimento;
    }

    @Transactional
    public List<ConsentimentoOpenFinance> listarConsentimentos(Long clienteId, String email) {
        validarTitular(clienteId, email);
        expirar(consentimentoRepository.findByClienteIdAndStatusAndDataExpiracaoLessThanEqual(
                clienteId, ConsentimentoOpenFinance.STATUS_ATIVO, LocalDateTime.now()));
        return consentimentoRepository.findByClienteIdOrderByDataSolicitacaoDesc(clienteId);
    }

    @Transactional
    public void revogarConsentimento(Long clienteId, String email, UUID consentimentoId) {
        validarTitular(clienteId, email);
        ConsentimentoOpenFinance consentimento = consentimentoRepository
                .findByClienteIdAndConsentimentoId(clienteId, consentimentoId)
                .orElseThrow(() -> new BusinessException("Consentimento nao encontrado"));

        if (!ConsentimentoOpenFinance.STATUS_ATIVO.equals(consentimento.getStatus())) {
            return;
        }

        LocalDateTime agora = LocalDateTime.now();
        if (!consentimento.getDataExpiracao().isAfter(agora)) {
            consentimento.setStatus(ConsentimentoOpenFinance.STATUS_EXPIRADO);
        } else {
            consentimento.setStatus(ConsentimentoOpenFinance.STATUS_REVOGADO);
            consentimento.setDataRevogacao(agora);
        }
        consentimentoRepository.save(consentimento);
    }

    private void validarTitular(Long clienteId, String email) {
        Cliente cliente = clienteId == null ? null : clienteRepository.findById(clienteId).orElse(null);
        if (cliente == null || email == null || cliente.getEmail() == null
                || !cliente.getEmail().equalsIgnoreCase(email)) {
            throw new BusinessException("Cliente nao encontrado");
        }
    }

    private void expirar(List<ConsentimentoOpenFinance> consentimentos) {
        if (consentimentos.isEmpty()) {
            return;
        }
        consentimentos.forEach(consentimento ->
                consentimento.setStatus(ConsentimentoOpenFinance.STATUS_EXPIRADO));
        consentimentoRepository.saveAll(consentimentos);
    }
}

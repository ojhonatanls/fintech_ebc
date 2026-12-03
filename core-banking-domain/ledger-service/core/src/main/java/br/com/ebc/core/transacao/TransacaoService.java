package br.com.ebc.core.transacao;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Serviço de Consulta e Gestão de Extratos.
 * Otimizado para leitura de grandes volumes de dados históricos.
 */
@Service
public class TransacaoService {

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private ContaRepository contaRepository;

    /**
     * Obtém extrato paginado para evitar estouro de memória em contas antigas.
     */
    public Page<Transacao> obterExtratoPaginado(Long contaId, int page, int size) {
        Conta conta = contaRepository.findById(contaId)
                .orElseThrow(() -> new BusinessException("Conta não encontrada"));

        // Em produção, usaríamos uma query nativa otimizada no Repository
        return transacaoRepository.findAll(PageRequest.of(page, size));
    }

    public List<Transacao> buscarPorPeriodo(Long contaId, String dataInicio, String dataFim) {
        // Lógica complexa de filtro por datas seria implementada aqui
        return transacaoRepository.findAll();
    }
}

package br.com.ebc.core.limite;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LimitePixAlteracaoRepository extends JpaRepository<LimitePixAlteracao, Long> {

    List<LimitePixAlteracao> findTop50ByContaIdOrderBySolicitadoEmDescIdDesc(Long contaId);

    Optional<LimitePixAlteracao> findTopByContaIdAndTipoAndStatusOrderBySolicitadoEmDescIdDesc(
            Long contaId,
            String tipo,
            String status);
}

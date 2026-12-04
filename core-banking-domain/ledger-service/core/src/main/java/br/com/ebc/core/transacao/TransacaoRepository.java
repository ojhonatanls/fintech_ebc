package br.com.ebc.core.transacao;

import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransacaoRepository extends JpaRepository<Transacao, Long> {

    List<Transacao> findByContaOrigemIdOrContaDestinoId(Long origem, Long destino);
    
    Transacao findByNossoNumero(String nossoNumero);

    Optional<Transacao> findByParcelaId(Long parcelaId);

    List<Transacao> findByCartaoIdAndTipoStartingWithAndStatusAndCriadoEmGreaterThanEqualAndCriadoEmLessThan(
            Long cartaoId,
            String tipo,
            String status,
            LocalDateTime inicio,
            LocalDateTime fim);

    Optional<Transacao> findByChaveIdempotencia(UUID chaveIdempotencia);
}

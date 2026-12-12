package br.com.ebc.core.cartao;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartaoContestacaoRepository extends JpaRepository<CartaoContestacao, Long> {
    Optional<CartaoContestacao> findByChaveIdempotencia(UUID chaveIdempotencia);
    Optional<CartaoContestacao> findByContestacaoId(UUID contestacaoId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CartaoContestacao c where c.contestacaoId = :contestacaoId")
    Optional<CartaoContestacao> findByContestacaoIdForUpdate(
            @Param("contestacaoId") UUID contestacaoId);
}

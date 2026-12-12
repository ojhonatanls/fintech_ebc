package br.com.ebc.core.cartao;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartaoPreAutorizacaoRepository extends JpaRepository<CartaoPreAutorizacao, Long> {
    Optional<CartaoPreAutorizacao> findByRetencaoId(UUID retencaoId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CartaoPreAutorizacao r where r.retencaoId = :retencaoId")
    Optional<CartaoPreAutorizacao> findByRetencaoIdForUpdate(@Param("retencaoId") UUID retencaoId);

    Optional<CartaoPreAutorizacao> findByChaveRede(String chaveRede);

    List<CartaoPreAutorizacao> findByCartaoIdAndStatusIn(
            Long cartaoId, List<String> status);
}

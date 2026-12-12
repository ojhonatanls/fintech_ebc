package br.com.ebc.core.cartao;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CartaoPreAutorizacaoCapturaRepository
        extends JpaRepository<CartaoPreAutorizacaoCaptura, Long> {
    Optional<CartaoPreAutorizacaoCaptura> findByCapturaId(UUID capturaId);
}

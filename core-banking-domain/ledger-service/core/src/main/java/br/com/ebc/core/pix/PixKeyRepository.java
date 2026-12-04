package br.com.ebc.core.pix;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PixKeyRepository extends JpaRepository<PixKey, Long> {

    List<PixKey> findByClienteIdOrderByCriadaEmDesc(Long clienteId);

    List<PixKey> findByClienteIdAndStatusOrderByCriadaEmDesc(Long clienteId, String status);

    Optional<PixKey> findByClienteIdAndChaveId(Long clienteId, UUID chaveId);

    Optional<PixKey> findByValorAndStatus(String valor, String status);

    boolean existsByValorAndStatus(String valor, String status);

    long countByContaIdAndStatus(Long contaId, String status);
}

package br.com.ebc.core.compliance;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
public interface AlertaPldRepository extends JpaRepository<AlertaPld, Long> {
    Optional<AlertaPld> findByTransacaoIdAndMotivo(Long transacaoId, String motivo);
    List<AlertaPld> findByClienteId(Long clienteId);
    List<AlertaPld> findByCriadoEmGreaterThanEqual(LocalDateTime inicio);
}

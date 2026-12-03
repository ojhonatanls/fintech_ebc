package br.com.ebc.core.investimento;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AtivoRepository extends JpaRepository<Ativo, Long> {
    Ativo findByCodigo(String codigo);
}

package br.com.ebc.core.investimento;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CarteiraRepository extends JpaRepository<Carteira, Long> {
    Carteira findByClienteId(Long clienteId);
}

package br.com.ebc.core.emprestimo;

import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.List;

public interface ParcelaRepository extends JpaRepository<Parcela, Long> {
    List<Parcela> findByDataVencimentoBeforeAndStatus(LocalDate data, String status);
}

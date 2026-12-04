package br.com.ebc.core.limite;

import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;

public interface LimiteDiarioRepository extends JpaRepository<LimiteDiario, Long> {

    LimiteDiario findByContaIdAndData(Long contaId, LocalDate data);
}

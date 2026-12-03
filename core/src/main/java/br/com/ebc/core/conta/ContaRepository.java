package br.com.ebc.core.conta;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ContaRepository extends JpaRepository<Conta, Long> {

    Conta findByNumero(String numero);

    List<Conta> findByClienteId(Long clienteId);
}

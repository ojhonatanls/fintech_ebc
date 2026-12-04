package br.com.ebc.core.cliente;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ClienteRepository extends JpaRepository<Cliente, Long> {

    Cliente findByCpf(String cpf);

    List<Cliente> findByEmailIgnoreCase(String email);
}

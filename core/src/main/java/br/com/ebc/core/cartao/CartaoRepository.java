package br.com.ebc.core.cartao;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface CartaoRepository extends JpaRepository<Cartao, Long> {
    List<Cartao> findByClienteId(Long clienteId);
    Cartao findByNumero(String numero);
}

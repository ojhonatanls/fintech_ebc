package br.com.ebc.core.transacao;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TransacaoRepository extends JpaRepository<Transacao, Long> {

    List<Transacao> findByContaOrigemIdOrContaDestinoId(Long origem, Long destino);
    
    Transacao findByNossoNumero(String nossoNumero);

    Optional<Transacao> findByParcelaId(Long parcelaId);
}

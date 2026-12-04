package br.com.ebc.core.limite;

import br.com.ebc.core.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

@Service
public class LimiteService {

    private static final BigDecimal LIMITE_DIARIO = new BigDecimal("20000.00");

    @Autowired
    private LimiteDiarioRepository repo;

    @Transactional
    public void consumir(Long contaId, BigDecimal valor) {
        LocalDate hoje = LocalDate.now();
        LimiteDiario l = repo.findByContaIdAndData(contaId, hoje);

        if (l == null) {
            l = new LimiteDiario();
            l.setContaId(contaId);
            l.setData(hoje);
            l.setTotal(BigDecimal.ZERO);
        }

        BigDecimal novo = l.getTotal().add(valor);
        if (novo.compareTo(LIMITE_DIARIO) > 0) {
            throw new BusinessException("Limite diario excedido");
        }

        l.setTotal(novo);
        repo.save(l);
    }

    public BigDecimal restante(Long contaId) {
        LimiteDiario l = repo.findByContaIdAndData(contaId, LocalDate.now());
        if (l == null) {
            return LIMITE_DIARIO;
        }
        return LIMITE_DIARIO.subtract(l.getTotal());
    }
}

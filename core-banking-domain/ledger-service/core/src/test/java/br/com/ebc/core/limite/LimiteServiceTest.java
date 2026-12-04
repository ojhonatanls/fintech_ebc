package br.com.ebc.core.limite;

import br.com.ebc.core.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LimiteServiceTest {

    @Mock
    private LimiteDiarioRepository repo;

    @InjectMocks
    private LimiteService service;

    @Test
    void consomeLimiteDeContaSemRegistroHoje() {
        when(repo.findByContaIdAndData(anyLong(), any(LocalDate.class))).thenReturn(null);

        service.consumir(1L, new BigDecimal("500.00"));
    }

    @Test
    void restanteSemRegistroEhOLimiteCheio() {
        when(repo.findByContaIdAndData(anyLong(), any(LocalDate.class))).thenReturn(null);

        assertEquals(new BigDecimal("20000.00"), service.restante(1L));
    }

    @Test
    void estouraLimiteDiario() {
        LimiteDiario l = new LimiteDiario();
        l.setContaId(1L);
        l.setData(LocalDate.now());
        l.setTotal(new BigDecimal("19900.00"));
        when(repo.findByContaIdAndData(anyLong(), any(LocalDate.class))).thenReturn(l);

        assertThrows(BusinessException.class,
                () -> service.consumir(1L, new BigDecimal("200.00")));
    }
}

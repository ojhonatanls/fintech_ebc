// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.openfinance.ConsentimentoOpenFinance;
import br.com.ebc.core.openfinance.ConsentimentoOpenFinanceRequest;
import br.com.ebc.core.openfinance.OpenFinanceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OpenFinanceControllerTest {

    @Mock
    private OpenFinanceService openFinanceService;

    @InjectMocks
    private OpenFinanceController controller;

    @Test
    void criaConsentimentoComEscoposEDevolveCreated() {
        ConsentimentoOpenFinanceRequest request = new ConsentimentoOpenFinanceRequest(
                42L,
                "Banco Parceiro",
                List.of("ACCOUNTS_BALANCES", "INVESTMENTS"));
        ConsentimentoOpenFinance consentimento = new ConsentimentoOpenFinance();
        when(openFinanceService.criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro",
                request.escopos())).thenReturn(consentimento);

        ResponseEntity<ConsentimentoOpenFinance> response = controller.criarConsentimento(
                "cliente@ebc.com",
                request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertSame(consentimento, response.getBody());
        verify(openFinanceService).criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro",
                List.of("ACCOUNTS_BALANCES", "INVESTMENTS"));
    }

    @Test
    void preservaRotaLegadaDeCriacaoDeConsentimento() {
        ConsentimentoOpenFinance consentimento = new ConsentimentoOpenFinance();
        when(openFinanceService.criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro")).thenReturn(consentimento);

        ResponseEntity<ConsentimentoOpenFinance> response = controller.compartilharDados(
                "cliente@ebc.com",
                42L,
                "Banco Parceiro");

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertSame(consentimento, response.getBody());
        verify(openFinanceService).criarConsentimento(
                42L,
                "cliente@ebc.com",
                "Banco Parceiro");
    }

    @Test
    void listaConsentimentosDoTitularAutenticado() {
        ConsentimentoOpenFinance consentimento = new ConsentimentoOpenFinance();
        List<ConsentimentoOpenFinance> consentimentos = List.of(consentimento);
        when(openFinanceService.listarConsentimentos(42L, "cliente@ebc.com"))
                .thenReturn(consentimentos);

        ResponseEntity<List<ConsentimentoOpenFinance>> response =
                controller.listarConsentimentos("cliente@ebc.com", 42L);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertSame(consentimentos, response.getBody());
        verify(openFinanceService).listarConsentimentos(42L, "cliente@ebc.com");
    }

    @Test
    void revogaConsentimentoSemCorpoDeResposta() {
        UUID consentimentoId = UUID.randomUUID();

        ResponseEntity<Void> response = controller.revogarConsentimento(
                "cliente@ebc.com",
                consentimentoId,
                42L);

        assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
        verify(openFinanceService).revogarConsentimento(
                42L,
                "cliente@ebc.com",
                consentimentoId);
    }
}

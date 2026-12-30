// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.pix.keys.PixKeyManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PixKeyServiceTest {

    @Mock
    private PixKeyRepository pixKeyRepository;

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private PixKeyManager pixKeyManager;

    @InjectMocks
    private PixKeyService service;

    @Test
    void registraCelularNormalizadoNaContaDoTitular() {
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com"))
                .thenReturn(List.of(cliente(7L)));
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta(31L, 7L, "ATIVA")));
        when(pixKeyRepository.countByContaIdAndStatus(31L, PixKey.STATUS_ATIVA)).thenReturn(0L);
        when(pixKeyRepository.existsByValorAndStatus("+5511999999999", PixKey.STATUS_ATIVA))
                .thenReturn(false);
        when(pixKeyManager.registerKey(PixKey.TIPO_CELULAR, "+5511999999999", 31L))
                .thenReturn("dict-owner-31");
        when(pixKeyRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        PixKeyResponse response = service.registrar(
                "cliente@ebc.com", new PixKeyRequest("celular", "(11) 99999-9999", 31L));

        assertEquals("+5511999999999", response.valor());
        assertEquals(PixKey.TIPO_CELULAR, response.tipo());
        assertEquals(PixKey.STATUS_ATIVA, response.status());
        assertNotNull(response.chaveId());
    }

    @Test
    void rejeitaContaQuePertenceAOutroCliente() {
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com"))
                .thenReturn(List.of(cliente(7L)));
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta(31L, 8L, "ATIVA")));

        assertThrows(BusinessException.class, () -> service.registrar(
                "cliente@ebc.com", new PixKeyRequest("EMAIL", "cliente@ebc.com", 31L)));

        verify(pixKeyManager, never()).registerKey(any(), any(), any());
    }

    @Test
    void exigeCpfComDigitosVerificadoresValidos() {
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com"))
                .thenReturn(List.of(cliente(7L)));
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta(31L, 7L, "ATIVA")));
        when(pixKeyRepository.countByContaIdAndStatus(31L, PixKey.STATUS_ATIVA)).thenReturn(0L);

        assertThrows(BusinessException.class, () -> service.registrar(
                "cliente@ebc.com", new PixKeyRequest("CPF", "111.111.111-11", 31L)));

        verify(pixKeyManager, never()).registerKey(any(), any(), any());
    }

    @Test
    void bloqueiaRegistroDeChaveJaAtivaNoDict() {
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com"))
                .thenReturn(List.of(cliente(7L)));
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta(31L, 7L, "ATIVA")));
        when(pixKeyRepository.countByContaIdAndStatus(31L, PixKey.STATUS_ATIVA)).thenReturn(0L);
        when(pixKeyRepository.existsByValorAndStatus("cliente@ebc.com", PixKey.STATUS_ATIVA))
                .thenReturn(true);

        assertThrows(BusinessException.class, () -> service.registrar(
                "cliente@ebc.com", new PixKeyRequest("EMAIL", "Cliente@Ebc.com", 31L)));

        verify(pixKeyManager, never()).registerKey(any(), any(), any());
    }

    @Test
    void removeChaveERegistraDataDaOperacao() {
        UUID chaveId = UUID.randomUUID();
        PixKey chave = new PixKey();
        chave.setChaveId(chaveId);
        chave.setClienteId(7L);
        chave.setContaId(31L);
        chave.setTipo(PixKey.TIPO_EMAIL);
        chave.setValor("cliente@ebc.com");
        chave.setStatus(PixKey.STATUS_ATIVA);
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com"))
                .thenReturn(List.of(cliente(7L)));
        when(pixKeyRepository.findByClienteIdAndChaveId(7L, chaveId)).thenReturn(Optional.of(chave));
        when(pixKeyRepository.save(chave)).thenReturn(chave);

        service.remover("cliente@ebc.com", chaveId);

        assertEquals(PixKey.STATUS_REMOVIDA, chave.getStatus());
        assertNotNull(chave.getRemovidaEm());
        verify(pixKeyManager).removeKey(PixKey.TIPO_EMAIL, "cliente@ebc.com", 31L);
    }

    @Test
    void resolveCelularInformadoSemCodigoDoPais() {
        PixKey chave = new PixKey();
        chave.setDictOwnerId("dict-owner-31");
        when(pixKeyRepository.findByValorAndStatus("(11) 99999-9999".toLowerCase(), PixKey.STATUS_ATIVA))
                .thenReturn(Optional.empty());
        when(pixKeyRepository.findByValorAndStatus("11999999999", PixKey.STATUS_ATIVA))
                .thenReturn(Optional.empty());
        when(pixKeyRepository.findByValorAndStatus("+5511999999999", PixKey.STATUS_ATIVA))
                .thenReturn(Optional.of(chave));

        assertEquals("dict-owner-31", service.buscarTitularDaChave("(11) 99999-9999"));
    }

    @Test
    void resolveContaAtivaDaChavePixNormalizada() {
        PixKey chave = new PixKey();
        chave.setContaId(31L);
        when(pixKeyRepository.findByValorAndStatusForUpdate("(11) 99999-9999", PixKey.STATUS_ATIVA))
                .thenReturn(Optional.empty());
        when(pixKeyRepository.findByValorAndStatusForUpdate("11999999999", PixKey.STATUS_ATIVA))
                .thenReturn(Optional.empty());
        when(pixKeyRepository.findByValorAndStatusForUpdate("+5511999999999", PixKey.STATUS_ATIVA))
                .thenReturn(Optional.of(chave));
        Conta conta = conta(31L, 7L, "ATIVA");
        conta.setNumero("2002");
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta));

        assertEquals(conta, service.resolverContaDestino("(11) 99999-9999"));
    }

    private Cliente cliente(Long id) {
        Cliente cliente = new Cliente();
        cliente.setId(id);
        cliente.setEmail("cliente@ebc.com");
        return cliente;
    }

    private Conta conta(Long id, Long clienteId, String status) {
        Conta conta = new Conta();
        conta.setId(id);
        conta.setClienteId(clienteId);
        conta.setStatus(status);
        return conta;
    }
}

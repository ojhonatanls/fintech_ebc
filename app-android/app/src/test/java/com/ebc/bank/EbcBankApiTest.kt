// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package com.ebc.bank

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class EbcBankApiTest {

    @Test
    fun loginUsesLedgerGatewayContractAndReturnsToken() {
        val requestPath = AtomicReference<String>()
        val requestMethod = AtomicReference<String>()
        val requestEmail = AtomicReference<String>()
        val requestPassword = AtomicReference<String>()
        withServer({ exchange ->
            requestPath.set(exchange.requestURI.path)
            requestMethod.set(exchange.requestMethod)
            val payload = JSONObject(exchange.requestBody.bufferedReader().use { it.readText() })
            requestEmail.set(payload.getString("email"))
            requestPassword.set(payload.getString("senha"))
            respond(exchange, 200, """{"token":"session-token"}""")
        }) { baseUrl ->
            val token = runBlocking {
                EbcBankApi(baseUrl).login("  person@example.test ", "password")
            }

            assertEquals("/api/ledger/auth/login", requestPath.get())
            assertEquals("POST", requestMethod.get())
            assertEquals("person@example.test", requestEmail.get())
            assertEquals("password", requestPassword.get())
            assertEquals("session-token", token)
        }
    }

    @Test
    fun rejectsBlankCredentialsBeforeOpeningAConnection() {
        val requests = AtomicReference(0)
        withServer({ exchange ->
            requests.updateAndGet { it + 1 }
            respond(exchange, 200, """{"token":"session-token"}""")
        }) { baseUrl ->
            val error = assertThrows(BankApiException::class.java) {
                runBlocking { EbcBankApi(baseUrl).login(" ", "password") }
            }

            assertEquals(null, error.statusCode)
            assertEquals(0, requests.get())
        }
    }

    @Test
    fun rejectsNonHttpServiceUrls() {
        val error = assertThrows(BankApiException::class.java) {
            runBlocking { EbcBankApi("file:///tmp").loadFeed("session-token") }
        }

        assertEquals("A URL do servico bancario nao e HTTP.", error.message)
    }

    @Test
    fun loadsFeedFromBffAndSendsBearerAuthorization() {
        val requestPath = AtomicReference<String>()
        val authorization = AtomicReference<String>()
        withServer({ exchange ->
            requestPath.set(exchange.requestURI.path)
            authorization.set(exchange.requestHeaders.getFirst("Authorization"))
            respond(
                exchange,
                200,
                """
                {
                  "geradoEm":"2026-12-07T10:00:00",
                  "saldoTotal":120.50,
                  "contas":[
                    {"contaId":9,"numero":"12345","agencia":"0001","saldo":120.50,"status":"ATIVA"}
                  ],
                  "ultimasTransacoes":[
                    {
                      "transacaoId":92,
                      "contaId":9,
                      "valor":-20.25,
                      "tipo":"PIX",
                      "descricao":"Pix recebido",
                      "status":"CONCLUIDA",
                      "criadaEm":"2026-12-07T09:00:00"
                    }
                  ]
                }
                """.trimIndent(),
            )
        }) { baseUrl ->
            val feed = runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }

            assertEquals("/api/bff/mobile/home-feed", requestPath.get())
            assertEquals("Bearer session-token", authorization.get())
            assertEquals("120.50", feed.balance)
            assertEquals(
                listOf("Agencia 0001 · Conta 12345 · R$ 120.50"),
                feed.accounts,
            )
            assertEquals(
                listOf("Pix recebido · Status: CONCLUIDA · R$ -20.25"),
                feed.transactions,
            )
        }
    }

    @Test
    fun loadsLegacyTransactionsWithoutStatus() {
        withServer({ exchange ->
            respond(
                exchange,
                200,
                """
                {
                  "saldoTotal":1.00,
                  "contas":[
                    {"contaId":9,"numero":"12345","agencia":"0001","saldo":1.00,"status":"ATIVA"}
                  ],
                  "ultimasTransacoes":[
                    {"transacaoId":92,"contaId":9,"valor":1.00,
                     "tipo":"CARTAO","descricao":"Compra","criadaEm":"2026-12-07T09:00:00"}
                  ]
                }
                """.trimIndent(),
            )
        }) { baseUrl ->
            val feed = runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }

            assertEquals(listOf("Compra · R$ 1.00"), feed.transactions)
        }
    }

    @Test
    fun acceptsNullStatusAndLegacyExtraFields() {
        withServer({ exchange ->
            respond(
                exchange,
                200,
                """
                {
                  "saldoTotal":0.01,
                  "contractRevision":"legacy-v1",
                  "contas":[
                    {"contaId":9,"numero":"12345","agencia":"0001","saldo":0.01,"status":"ATIVA"}
                  ],
                  "ultimasTransacoes":[
                    {"transacaoId":93,"contaId":9,"valor":0.01,
                     "tipo":"CARTAO","descricao":"Compra","status":null,
                     "criadaEm":"2026-12-07T09:00:00","legacyReference":null}
                  ]
                }
                """.trimIndent(),
            )
        }) { baseUrl ->
            val feed = runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }

            assertEquals("0.01", feed.balance)
            assertEquals(listOf("Compra · R$ 0.01"), feed.transactions)
        }
    }

    @Test
    fun rejectsFeedWithoutBalanceInsteadOfDisplayingZero() {
        withServer({ exchange ->
            respond(exchange, 200, """{"contas":[],"ultimasTransacoes":[]}""")
        }) { baseUrl ->
            val error = assertThrows(BankApiException::class.java) {
                runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }
            }

            assertEquals(null, error.statusCode)
            assertEquals("O servico nao retornou o valor saldoTotal.", error.message)
        }
    }

    @Test
    fun rejectsFractionalCentValuesWithoutRounding() {
        withServer({ exchange ->
            respond(
                exchange,
                200,
                """{"saldoTotal":1.001,"contas":[],"ultimasTransacoes":[]}""",
            )
        }) { baseUrl ->
            val error = assertThrows(BankApiException::class.java) {
                runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }
            }

            assertEquals("O servico retornou um valor invalido em saldoTotal.", error.message)
        }
    }

    @Test
    fun reportsExpiredSessionsWithHttpStatus() {
        withServer({ exchange ->
            respond(exchange, 401, """{"message":"expired"}""")
        }) { baseUrl ->
            val error = assertThrows(BankApiException::class.java) {
                runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }
            }

            assertEquals(401, error.statusCode)
            assertEquals("Credenciais invalidas ou sessao expirada.", error.message)
        }
    }

    @Test
    fun rejectsMalformedJsonAndInvalidListEntries() {
        withServer({ exchange ->
            respond(exchange, 200, "{")
        }) { baseUrl ->
            val error = assertThrows(BankApiException::class.java) {
                runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }
            }
            assertEquals("O servico bancario retornou dados invalidos.", error.message)
        }

        withServer({ exchange ->
            respond(
                exchange,
                200,
                """{"saldoTotal":0,"contas":[null],"ultimasTransacoes":[]}""",
            )
        }) { baseUrl ->
            val error = assertThrows(BankApiException::class.java) {
                runBlocking { EbcBankApi(baseUrl).loadFeed("session-token") }
            }
            assertEquals("O servico retornou um item invalido na lista.", error.message)
        }
    }

    private fun withServer(
        handler: (HttpExchange) -> Unit,
        action: suspend (String) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        val executor = Executors.newSingleThreadExecutor()
        server.executor = executor
        server.createContext("/", handler)
        server.start()
        try {
            runBlocking {
                action("http://127.0.0.1:${server.address.port}")
            }
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private fun respond(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}

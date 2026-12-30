// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package com.ebc.bank

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL

data class BankFeed(
    val balance: String,
    val accounts: List<String>,
    val transactions: List<String>
)

class BankApiException(
    val statusCode: Int?,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

class EbcBankApi(private val baseUrl: String) {

    suspend fun login(email: String, password: String): String = withContext(Dispatchers.IO) {
        val normalizedEmail = email.trim()
        if (normalizedEmail.isBlank() || password.isBlank()) {
            throw BankApiException(null, "Informe e-mail e senha para entrar.")
        }
        val response = request(
            path = "/api/ledger/auth/login",
            method = "POST",
            body = JSONObject()
                .put("email", normalizedEmail)
                .put("senha", password)
        )
        requiredText(response, "token")
    }

    suspend fun loadFeed(token: String): BankFeed = withContext(Dispatchers.IO) {
        val normalizedToken = token.trim()
        if (normalizedToken.isBlank() || normalizedToken.any(Char::isWhitespace)) {
            throw BankApiException(null, "A sessao informada e invalida.")
        }
        val response = request(
            path = "/api/bff/mobile/home-feed",
            authorization = normalizedToken
        )
        BankFeed(
            balance = requiredAmount(response, "saldoTotal"),
            accounts = requiredArray(response, "contas").toDisplayLines { conta ->
                requiredPositiveLong(conta, "contaId")
                val agency = requiredText(conta, "agencia")
                val number = requiredText(conta, "numero")
                val balance = requiredAmount(conta, "saldo")
                "Agencia $agency · Conta $number · R$ $balance"
            },
            transactions = requiredArray(response, "ultimasTransacoes").toDisplayLines { transaction ->
                requiredPositiveLong(transaction, "transacaoId")
                requiredPositiveLong(transaction, "contaId")
                val description = optionalText(transaction, "descricao")
                    ?: optionalText(transaction, "tipo")
                    ?: throw BankApiException(null, "O servico retornou uma transacao sem descricao.")
                val amount = requiredAmount(transaction, "valor")
                val status = optionalText(transaction, "status")
                    ?.let { "Status: $it" }
                listOfNotNull(description, status, "R$ $amount").joinToString(" · ")
            }
        )
    }

    private fun request(
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        authorization: String? = null
    ): JSONObject {
        val connection = try {
            URL("${baseUrl.trimEnd('/')}$path").openConnection() as? HttpURLConnection
                ?: throw BankApiException(null, "A URL do servico bancario nao e HTTP.")
        } catch (error: IOException) {
            throw BankApiException(null, "Nao foi possivel conectar ao servico bancario.", error)
        }

        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            authorization?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            body?.let { payload ->
                connection.outputStream.bufferedWriter(Charsets.UTF_8).use {
                    it.write(payload.toString())
                }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw BankApiException(
                    status,
                    if (status == 401) "Credenciais invalidas ou sessao expirada."
                    else "Servico bancario indisponivel. Tente novamente."
                )
            }
            if (response.isBlank()) {
                throw BankApiException(status, "O servico bancario retornou uma resposta vazia.")
            }
            return try {
                JSONObject(response)
            } catch (error: JSONException) {
                throw BankApiException(status, "O servico bancario retornou dados invalidos.", error)
            }
        } catch (error: IOException) {
            throw BankApiException(null, "A comunicacao com o servico bancario falhou.", error)
        } finally {
            connection.disconnect()
        }
    }

    private fun requiredArray(response: JSONObject, field: String): JSONArray =
        response.optJSONArray(field)
            ?: throw BankApiException(null, "O servico nao retornou a lista $field.")

    private fun requiredText(response: JSONObject, field: String): String =
        optionalText(response, field)
            ?: throw BankApiException(null, "O servico nao retornou o campo $field.")

    private fun optionalText(response: JSONObject, field: String): String? =
        (response.opt(field) as? String)?.trim()?.takeIf(String::isNotBlank)

    private fun requiredAmount(response: JSONObject, field: String): String {
        val rawAmount = when (val value = response.opt(field)) {
            is BigDecimal -> value.toPlainString()
            is Number -> value.toString()
            is String -> value.trim()
            else -> ""
        }
        if (rawAmount.isBlank()) {
            throw BankApiException(null, "O servico nao retornou o valor $field.")
        }
        val amount = try {
            BigDecimal(rawAmount)
        } catch (error: NumberFormatException) {
            throw BankApiException(null, "O servico retornou um valor invalido em $field.", error)
        }
        return try {
            amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString()
        } catch (error: ArithmeticException) {
            throw BankApiException(null, "O servico retornou um valor invalido em $field.", error)
        }
    }

    private fun requiredPositiveLong(response: JSONObject, field: String): Long {
        val rawValue = when (val value = response.opt(field)) {
            is Number -> value.toString()
            is String -> value.trim()
            else -> ""
        }
        val parsedValue = rawValue.toLongOrNull()
        if (parsedValue == null || parsedValue <= 0) {
            throw BankApiException(null, "O servico retornou um identificador invalido em $field.")
        }
        return parsedValue
    }

    private fun JSONArray.toDisplayLines(format: (JSONObject) -> String): List<String> =
        (0 until length()).map { index ->
            val item = optJSONObject(index)
                ?: throw BankApiException(null, "O servico retornou um item invalido na lista.")
            format(item)
        }
}

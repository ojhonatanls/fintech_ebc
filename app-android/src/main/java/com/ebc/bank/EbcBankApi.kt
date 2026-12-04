package com.ebc.bank

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class BankFeed(
    val balance: String,
    val accounts: List<String>,
    val transactions: List<String>
)

class EbcBankApi(private val baseUrl: String) {

    suspend fun login(email: String, password: String): String = withContext(Dispatchers.IO) {
        val response = request(
            path = "/api/ledger/auth/login",
            method = "POST",
            body = JSONObject()
                .put("email", email.trim())
                .put("senha", password)
        )
        response.optString("token").takeIf(String::isNotBlank)
            ?: throw IllegalStateException("O servico nao retornou uma sessao valida.")
    }

    suspend fun loadFeed(token: String): BankFeed = withContext(Dispatchers.IO) {
        val response = request(
            path = "/api/bff/mobile/home-feed",
            authorization = token
        )
        BankFeed(
            balance = response.optString("saldoTotal", "0.00"),
            accounts = response.optJSONArray("contas").toDisplayLines { conta ->
                "Agencia ${conta.optString("agencia")} · Conta ${conta.optString("numero")} · " +
                    "R$ ${conta.optString("saldo", "0.00")}"
            },
            transactions = response.optJSONArray("ultimasTransacoes").toDisplayLines { transacao ->
                "${transacao.optString("descricao", transacao.optString("tipo"))} · " +
                    "R$ ${transacao.optString("valor", "0.00")}"
            }
        )
    }

    private fun request(
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        authorization: String? = null
    ): JSONObject {
        val connection = URL("${baseUrl.trimEnd('/')}$path").openConnection() as HttpURLConnection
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
                connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IllegalStateException(
                    if (status == 401) "Credenciais invalidas ou sessao expirada."
                    else "Servico bancario indisponivel. Tente novamente."
                )
            }
            return JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONArray?.toDisplayLines(format: (JSONObject) -> String): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            optJSONObject(index)?.let(format)
        }
    }
}

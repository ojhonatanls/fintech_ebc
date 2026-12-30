// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package com.ebc.bank

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val api = EbcBankApi(BuildConfig.EBC_API_BASE_URL)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BankHome(api)
                }
            }
        }
    }
}

@Composable
private fun BankHome(api: EbcBankApi) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<String?>(null) }
    var feed by remember { mutableStateOf<BankFeed?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Evolution Bank", style = MaterialTheme.typography.headlineMedium)
        feed?.let { resumo ->
            Text("Saldo total", style = MaterialTheme.typography.titleMedium)
            Text("R$ ${resumo.balance}", style = MaterialTheme.typography.headlineSmall)
            Text("Contas", style = MaterialTheme.typography.titleMedium)
            resumo.accounts.forEach { Text(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = !loading,
                    onClick = {
                        val activeToken = token
                        if (activeToken != null) {
                            loading = true
                            message = ""
                            scope.launch {
                                try {
                                    feed = api.loadFeed(activeToken)
                                } catch (exception: BankApiException) {
                                    message = exception.message
                                        ?: "Nao foi possivel atualizar sua conta."
                                    if (exception.statusCode == 401) {
                                        token = null
                                        feed = null
                                        password = ""
                                    }
                                } finally {
                                    loading = false
                                }
                            }
                        }
                    }
                ) {
                    Text("Atualizar")
                }
                Button(
                    enabled = !loading,
                    onClick = {
                        token = null
                        feed = null
                        password = ""
                        message = ""
                    }
                ) {
                    Text("Sair")
                }
                if (loading) CircularProgressIndicator()
            }
            if (message.isNotBlank()) {
                Text(message, color = MaterialTheme.colorScheme.error)
            }
            Text("Movimentacoes recentes", style = MaterialTheme.typography.titleMedium)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(resumo.transactions) { Text(it) }
            }
        } ?: run {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("E-mail") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Senha") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = !loading && email.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        loading = true
                        message = ""
                        scope.launch {
                            try {
                                val activeToken = api.login(email, password)
                                val homeFeed = api.loadFeed(activeToken)
                                token = activeToken
                                feed = homeFeed
                            } catch (exception: BankApiException) {
                                message = exception.message ?: "Nao foi possivel carregar sua conta."
                            } finally {
                                loading = false
                            }
                        }
                    }
                ) {
                    Text("Entrar")
                }
                if (loading) CircularProgressIndicator()
            }
            if (message.isNotBlank()) {
                Text(message, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

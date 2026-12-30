// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

import SwiftUI

@MainActor
struct ContentView: View {
    private let api = EbcAPI()
    @State private var email = ""
    @State private var password = ""
    @State private var accessToken: String?
    @State private var feed: HomeFeed?
    @State private var errorMessage: String?
    @State private var isLoading = false
    @FocusState private var passwordIsFocused: Bool

    var body: some View {
        NavigationStack {
            Group {
                if let feed {
                    accountOverview(feed)
                } else {
                    signInForm
                }
            }
            .navigationTitle("Evolution Bank")
            .toolbar {
                if feed != nil {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button {
                            Task { await atualizarFeed() }
                        } label: {
                            Label("Atualizar", systemImage: "arrow.clockwise")
                        }
                        .disabled(isLoading)
                        .accessibilityIdentifier("home.refresh")
                    }
                }
            }
        }
    }

    private var signInForm: some View {
        VStack(spacing: 18) {
            Image(systemName: "building.columns.fill")
                .font(.system(size: 42))
                .foregroundStyle(.purple)
                .accessibilityHidden(true)
            TextField("E-mail", text: $email)
                .keyboardType(.emailAddress)
                .textContentType(.emailAddress)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.next)
                .onSubmit { passwordIsFocused = true }
                .accessibilityIdentifier("login.email")
            SecureField("Senha", text: $password)
                .textContentType(.password)
                .focused($passwordIsFocused)
                .submitLabel(.go)
                .onSubmit { Task { await entrar() } }
                .accessibilityIdentifier("login.password")
            if let errorMessage {
                Text(errorMessage)
                    .foregroundStyle(.red)
                    .accessibilityIdentifier("login.error")
            }
            Button {
                Task { await entrar() }
            } label: {
                if isLoading {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                } else {
                    Text("Entrar")
                        .frame(maxWidth: .infinity)
                }
            }
            .buttonStyle(.borderedProminent)
            .disabled(
                isLoading
                    || email.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    || password.isEmpty
            )
            .accessibilityIdentifier("login.submit")
        }
        .textFieldStyle(.roundedBorder)
        .padding()
        .frame(maxWidth: 420)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func accountOverview(_ feed: HomeFeed) -> some View {
        List {
            Section("Resumo") {
                Text(feed.saldoTotal, format: .currency(code: "BRL"))
                    .font(.title2.weight(.semibold))
                    .accessibilityIdentifier("home.balance")
                if let dataGeracao = feed.dataGeracao {
                    Text("Atualizado \(dataGeracao.formatted(date: .abbreviated, time: .shortened))")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            Section("Contas") {
                if feed.contas.isEmpty {
                    ContentUnavailableView(
                        "Nenhuma conta",
                        systemImage: "creditcard",
                        description: Text("As contas vinculadas aparecerao aqui.")
                    )
                } else {
                    ForEach(feed.contas) { conta in
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Agencia \(conta.agencia) · Conta \(conta.numero)")
                                .font(.headline)
                            HStack {
                                Text(conta.saldo, format: .currency(code: "BRL"))
                                Spacer()
                                Text(conta.status)
                            }
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        }
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier("home.account.\(conta.contaId)")
                    }
                }
            }
            Section("Movimentacoes recentes") {
                if feed.ultimasTransacoes.isEmpty {
                    ContentUnavailableView(
                        "Sem movimentacoes",
                        systemImage: "arrow.left.arrow.right",
                        description: Text("As movimentacoes recentes aparecerao aqui.")
                    )
                } else {
                    ForEach(feed.ultimasTransacoes) { transacao in
                        VStack(alignment: .leading, spacing: 4) {
                            Text(
                                transacao.descricao.flatMap {
                                    $0.isEmpty ? nil : $0
                                } ?? transacao.tipo
                            )
                                .font(.headline)
                            HStack {
                                Text(transacao.tipo)
                                Spacer()
                                Text(transacao.valor, format: .currency(code: "BRL"))
                            }
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            if let status = transacao.status?.trimmingCharacters(
                                in: .whitespacesAndNewlines
                            ),
                               !status.isEmpty {
                                Text(status)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Text(transacao.criadaEm)
                                .font(.caption)
                                .foregroundStyle(.tertiary)
                        }
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier("home.transaction.\(transacao.transacaoId)")
                    }
                }
            }
            if let errorMessage {
                Section {
                    Label(errorMessage, systemImage: "exclamationmark.triangle.fill")
                        .foregroundStyle(.red)
                        .accessibilityIdentifier("home.error")
                }
            }
            Section {
                Button("Sair", role: .destructive, action: sair)
                    .accessibilityIdentifier("home.logout")
            }
        }
        .listStyle(.insetGrouped)
        .refreshable { await atualizarFeed() }
    }

    private func entrar() async {
        guard !isLoading else { return }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let token = try await api.login(email: email, password: password)
            let loadedFeed = try await api.homeFeed(token: token)
            accessToken = token
            feed = loadedFeed
            password = ""
            passwordIsFocused = false
        } catch {
            errorMessage = mensagem(for: error)
        }
    }

    private func atualizarFeed() async {
        guard !isLoading, let accessToken else { return }
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            feed = try await api.homeFeed(token: accessToken)
        } catch EbcAPIError.unauthorized {
            sair()
            errorMessage = EbcAPIError.unauthorized.localizedDescription
        } catch {
            errorMessage = mensagem(for: error)
        }
    }

    private func sair() {
        accessToken = nil
        feed = nil
        password = ""
        errorMessage = nil
        passwordIsFocused = false
    }

    private func mensagem(for error: Error) -> String {
        (error as? LocalizedError)?.errorDescription
            ?? "Nao foi possivel concluir a operacao. Tente novamente."
    }
}

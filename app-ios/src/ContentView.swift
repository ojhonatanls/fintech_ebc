import SwiftUI

struct ContentView: View {
    private let api = EbcAPI()
    @State private var email = ""
    @State private var password = ""
    @State private var feed: HomeFeed?
    @State private var errorMessage: String?
    @State private var isLoading = false

    var body: some View {
        NavigationStack {
            Group {
                if let feed {
                    accountOverview(feed)
                } else {
                    signInForm
                }
            }
            .padding()
            .navigationTitle("Evolution Bank")
        }
    }

    private var signInForm: some View {
        VStack(spacing: 18) {
            Image(systemName: "building.columns.fill")
                .font(.system(size: 42))
                .foregroundStyle(.purple)
                .accessibilityHidden(true)
            TextField("E-mail", text: $email)
                .accessibilityIdentifier("login.email")
            SecureField("Senha", text: $password)
                .accessibilityIdentifier("login.password")
            if let errorMessage {
                Text(errorMessage)
                    .foregroundStyle(.red)
                    .accessibilityIdentifier("login.error")
            }
            Button(action: entrar) {
                if isLoading {
                    ProgressView()
                } else {
                    Text("Entrar")
                        .frame(maxWidth: .infinity)
                }
            }
            .buttonStyle(.borderedProminent)
            .disabled(isLoading || email.isEmpty || password.isEmpty)
            .accessibilityIdentifier("login.submit")
        }
        .textFieldStyle(.roundedBorder)
        .frame(maxWidth: 420)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func accountOverview(_ feed: HomeFeed) -> some View {
        List {
            Section("Saldo total") {
                Text(feed.saldoTotal, format: .currency(code: "BRL"))
                    .font(.title2.weight(.semibold))
                    .accessibilityIdentifier("home.balance")
            }
            Section("Contas") {
                ForEach(feed.contas) { conta in
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Agencia \(conta.agencia) · Conta \(conta.numero)")
                        Text(conta.saldo, format: .currency(code: "BRL"))
                            .foregroundStyle(.secondary)
                    }
                }
            }
            Section("Movimentacoes recentes") {
                ForEach(feed.ultimasTransacoes) { transacao in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(transacao.descricao ?? transacao.tipo)
                        Text(transacao.valor, format: .currency(code: "BRL"))
                            .foregroundStyle(.secondary)
                    }
                }
            }
            Section {
                Button("Sair", role: .destructive) {
                    self.feed = nil
                    password = ""
                }
            }
        }
        .listStyle(.insetGrouped)
    }

    private func entrar() {
        isLoading = true
        errorMessage = nil
        Task {
            do {
                let token = try await api.login(email: email, password: password)
                feed = try await api.homeFeed(token: token)
                password = ""
            } catch {
                errorMessage = error.localizedDescription
            }
            isLoading = false
        }
    }
}

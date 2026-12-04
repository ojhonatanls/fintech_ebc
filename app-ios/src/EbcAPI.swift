import Foundation

struct EbcAPI {
    private let baseURL: String
    private let session: URLSession

    init() {
        let configuredURL = ProcessInfo.processInfo.environment["EBC_API_BASE_URL"]
            ?? "http://localhost:8088"
        baseURL = configuredURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let configuration = URLSessionConfiguration.ephemeral
        configuration.allowsLocalNetworking = true
        session = URLSession(configuration: configuration)
    }

    func login(email: String, password: String) async throws -> String {
        let response: LoginResponse = try await request(
            path: "/api/ledger/auth/login",
            method: "POST",
            body: try JSONEncoder().encode(LoginRequest(
                email: email.trimmingCharacters(in: .whitespacesAndNewlines),
                senha: password))
        )
        guard !response.token.isEmpty else {
            throw EbcAPIError.invalidResponse
        }
        return response.token
    }

    func homeFeed(token: String) async throws -> HomeFeed {
        try await request(
            path: "/api/bff/mobile/home-feed",
            method: "GET",
            token: token
        )
    }

    private func request<Response: Decodable>(
        path: String,
        method: String,
        token: String? = nil,
        body: Data? = nil
    ) async throws -> Response {
        guard let rootURL = URL(string: baseURL),
              let url = URL(string: path, relativeTo: rootURL) else {
            throw EbcAPIError.invalidResponse
        }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = 15
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
            request.httpBody = body
        }
        if let token {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }

        let (data, response) = try await session.data(for: request)
        guard let httpResponse = response as? HTTPURLResponse else {
            throw EbcAPIError.invalidResponse
        }
        guard (200...299).contains(httpResponse.statusCode) else {
            if httpResponse.statusCode == 401 {
                throw EbcAPIError.unauthorized
            }
            throw EbcAPIError.serviceUnavailable
        }
        do {
            return try JSONDecoder().decode(Response.self, from: data)
        } catch {
            throw EbcAPIError.invalidResponse
        }
    }
}

private struct LoginRequest: Encodable {
    let email: String
    let senha: String
}

private struct LoginResponse: Decodable {
    let token: String
}

struct HomeFeed: Decodable {
    let saldoTotal: Decimal
    let contas: [AccountSummary]
    let ultimasTransacoes: [TransactionSummary]
}

struct AccountSummary: Decodable, Identifiable {
    let contaId: Int64
    let numero: String
    let agencia: String
    let saldo: Decimal
    let status: String

    var id: Int64 { contaId }
}

struct TransactionSummary: Decodable, Identifiable {
    let transacaoId: Int64
    let contaId: Int64
    let valor: Decimal
    let tipo: String
    let descricao: String?
    let criadaEm: String

    var id: Int64 { transacaoId }
}

enum EbcAPIError: LocalizedError {
    case unauthorized
    case serviceUnavailable
    case invalidResponse

    var errorDescription: String? {
        switch self {
        case .unauthorized:
            return "Credenciais invalidas ou sessao expirada."
        case .serviceUnavailable:
            return "Servico bancario indisponivel. Tente novamente."
        case .invalidResponse:
            return "O servico retornou uma resposta invalida."
        }
    }
}

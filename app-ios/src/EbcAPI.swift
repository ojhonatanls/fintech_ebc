// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

struct EbcAPI {
    private let baseURL: String
    private let session: URLSession

    init(baseURL: String? = nil, session: URLSession? = nil) {
        let configuredURL = baseURL
            ?? ProcessInfo.processInfo.environment["EBC_API_BASE_URL"]
            ?? "http://localhost:8088"
        self.baseURL = configuredURL
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if let session {
            self.session = session
        } else {
            let configuration = URLSessionConfiguration.ephemeral
            configuration.urlCache = nil
            configuration.httpCookieStorage = nil
            configuration.httpShouldSetCookies = false
            configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
            self.session = URLSession(configuration: configuration)
        }
    }

    func login(email: String, password: String) async throws -> String {
        let normalizedEmail = email.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !normalizedEmail.isEmpty, !password.isEmpty else {
            throw EbcAPIError.invalidInput
        }
        let response: LoginResponse = try await request(
            path: "/api/ledger/auth/login",
            method: "POST",
            body: try JSONEncoder().encode(
                LoginRequest(email: normalizedEmail, senha: password))
        )
        let token = response.token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !token.isEmpty, !token.contains(where: { $0.isWhitespace || $0.isNewline }) else {
            throw EbcAPIError.invalidResponse
        }
        return token
    }

    func homeFeed(token: String) async throws -> HomeFeed {
        let token = token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !token.isEmpty, !token.contains(where: { $0.isWhitespace || $0.isNewline }) else {
            throw EbcAPIError.unauthorized
        }
        let feed: HomeFeed = try await request(
            path: "/api/bff/mobile/home-feed",
            method: "GET",
            token: token
        )
        try feed.validate()
        return feed
    }

    private func request<Response: Decodable>(
        path: String,
        method: String,
        token: String? = nil,
        body: Data? = nil
    ) async throws -> Response {
        let url = try makeURL(path: path)
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = 15
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
            request.httpBody = body
        }
        if let token {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await load(request)
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as URLError {
            if error.code == .cancelled {
                throw CancellationError()
            }
            throw EbcAPIError.serviceUnavailable
        }
        guard let httpResponse = response as? HTTPURLResponse else {
            throw EbcAPIError.invalidResponse
        }
        guard (200...299).contains(httpResponse.statusCode) else {
            switch httpResponse.statusCode {
            case 401:
                throw EbcAPIError.unauthorized
            case 403:
                throw EbcAPIError.forbidden
            case 429:
                throw EbcAPIError.rateLimited
            case 500...599:
                throw EbcAPIError.serviceUnavailable
            default:
                throw EbcAPIError.requestRejected(statusCode: httpResponse.statusCode)
            }
        }
        do {
            return try JSONDecoder().decode(Response.self, from: data)
        } catch is DecodingError {
            throw EbcAPIError.invalidResponse
        }
    }

    private func load(_ request: URLRequest) async throws -> (Data, URLResponse) {
#if canImport(FoundationNetworking)
        try await withCheckedThrowingContinuation {
            (continuation: CheckedContinuation<(Data, URLResponse), Error>) in
            session.dataTask(with: request) { data, response, error in
                if let error {
                    continuation.resume(throwing: error)
                } else if let data, let response {
                    continuation.resume(returning: (data, response))
                } else {
                    continuation.resume(throwing: EbcAPIError.invalidResponse)
                }
            }
            .resume()
        }
#else
        try await session.data(for: request)
#endif
    }

    private func makeURL(path: String) throws -> URL {
        guard path.hasPrefix("/"),
              var components = URLComponents(string: baseURL),
              let scheme = components.scheme?.lowercased(),
              let host = components.host?.lowercased(),
              components.user == nil,
              components.password == nil,
              components.query == nil,
              components.fragment == nil else {
            throw EbcAPIError.invalidConfiguration
        }
        let localHosts: Set<String> = ["localhost", "127.0.0.1", "::1", "[::1]"]
        guard scheme == "https" || (scheme == "http" && localHosts.contains(host)) else {
            throw EbcAPIError.invalidConfiguration
        }
        components.path = path
        guard let url = components.url else {
            throw EbcAPIError.invalidConfiguration
        }
        return url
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
    let geradoEm: String
    let saldoTotal: Decimal
    let contas: [AccountSummary]
    let ultimasTransacoes: [TransactionSummary]

    var dataGeracao: Date? {
        Self.parseInstant(geradoEm)
    }

    func validate() throws {
        guard Self.parseInstant(geradoEm) != nil,
              contas.count <= 500,
              ultimasTransacoes.count <= 500,
              Self.hasAtMostTwoFractionalDigits(saldoTotal) else {
            throw EbcAPIError.invalidResponse
        }

        let accountIds = contas.map(\.contaId)
        let accountIdSet = Set(accountIds)
        guard accountIdSet.count == accountIds.count,
              contas.allSatisfy({
                  $0.contaId > 0
                      && !$0.numero.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                      && !$0.agencia.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                      && !$0.status.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                      && Self.hasAtMostTwoFractionalDigits($0.saldo)
              }),
              contas.reduce(Decimal.zero, { $0 + $1.saldo }) == saldoTotal else {
            throw EbcAPIError.invalidResponse
        }

        let transactionIds = ultimasTransacoes.map(\.transacaoId)
        let transactionIdSet = Set(transactionIds)
        guard transactionIdSet.count == transactionIds.count,
              ultimasTransacoes.allSatisfy({
                  $0.transacaoId > 0
                      && accountIdSet.contains($0.contaId)
                      && !$0.tipo.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                      && !$0.criadaEm.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                      && $0.status?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty != true
                      && Self.hasAtMostTwoFractionalDigits($0.valor)
              }) else {
            throw EbcAPIError.invalidResponse
        }
    }

    private static func parseInstant(_ value: String) -> Date? {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = formatter.date(from: value) {
            return date
        }
        formatter.formatOptions = [.withInternetDateTime]
        return formatter.date(from: value)
    }

    private static func hasAtMostTwoFractionalDigits(_ value: Decimal) -> Bool {
        var source = value
        var rounded = Decimal()
        NSDecimalRound(&rounded, &source, 2, .plain)
        return rounded == value
    }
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
    let status: String?
    let criadaEm: String

    var id: Int64 { transacaoId }
}

enum EbcAPIError: LocalizedError, Equatable {
    case unauthorized
    case forbidden
    case rateLimited
    case serviceUnavailable
    case invalidResponse
    case invalidConfiguration
    case invalidInput
    case requestRejected(statusCode: Int)

    var errorDescription: String? {
        switch self {
        case .unauthorized:
            return "Credenciais invalidas ou sessao expirada."
        case .forbidden:
            return "A conta nao tem permissao para acessar este recurso."
        case .rateLimited:
            return "Muitas tentativas. Aguarde e tente novamente."
        case .serviceUnavailable:
            return "Servico bancario indisponivel. Tente novamente."
        case .invalidResponse:
            return "O servico retornou uma resposta invalida."
        case .invalidConfiguration:
            return "A configuracao do servico bancario e invalida."
        case .invalidInput:
            return "Informe e-mail e senha."
        case .requestRejected(let statusCode):
            return "A solicitacao foi rejeitada pelo servico (HTTP \(statusCode))."
        }
    }
}

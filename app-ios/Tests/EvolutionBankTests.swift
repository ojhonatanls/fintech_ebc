import XCTest

#if os(Linux)
@testable import EbcNetworking
#else
@testable import EvolutionBank
#endif

final class EvolutionBankTests: XCTestCase {

    func testDecodesAndValidatesBffMobileHomeFeed() throws {
        let feed = try decodeFeed(Self.makeFeed())

        try feed.validate()

        XCTAssertEqual(feed.saldoTotal, Decimal(string: "120.50"))
        XCTAssertEqual(feed.contas.count, 1)
        XCTAssertEqual(feed.ultimasTransacoes.first?.contaId, 101)
        XCTAssertNotNil(feed.dataGeracao)
    }

    func testRejectsUnbalancedTotalsAndDuplicateIdentifiers() throws {
        let unbalanced = try decodeFeed(Self.makeFeed(total: "120.51"))
        XCTAssertThrowsError(try unbalanced.validate())

        let duplicateAccounts = Self.account(id: 101) + "," + Self.account(id: 101)
        let duplicateAccountFeed = try decodeFeed(
            Self.makeFeed(accounts: "[\(duplicateAccounts)]")
        )
        XCTAssertThrowsError(try duplicateAccountFeed.validate())

        let duplicateTransactions = Self.transaction(id: 9001)
            + ","
            + Self.transaction(id: 9001)
        let duplicateTransactionFeed = try decodeFeed(
            Self.makeFeed(transactions: "[\(duplicateTransactions)]")
        )
        XCTAssertThrowsError(try duplicateTransactionFeed.validate())
    }

    func testRejectsInvalidMoneyOrTransactionAccountReferences() throws {
        let subCentFeed = try decodeFeed(
            Self.makeFeed(transactions: "[\(Self.transaction(amount: "12.345"))]")
        )
        XCTAssertThrowsError(try subCentFeed.validate())

        let orphanFeed = try decodeFeed(
            Self.makeFeed(transactions: "[\(Self.transaction(accountId: 999))]")
        )
        XCTAssertThrowsError(try orphanFeed.validate())
    }

    func testRejectsMalformedGenerationTimeAndOversizedFeeds() throws {
        let malformedDate = try decodeFeed(Self.makeFeed(generatedAt: "yesterday"))
        XCTAssertThrowsError(try malformedDate.validate())

        let tooManyAccounts = Array(
            repeating: Self.account(id: 101),
            count: 501
        ).joined(separator: ",")
        let oversizedFeed = try decodeFeed(
            Self.makeFeed(accounts: "[\(tooManyAccounts)]")
        )
        XCTAssertThrowsError(try oversizedFeed.validate())
    }

    func testRejectsEmptyCredentialsBeforeMakingARequest() async {
        let api = EbcAPI(baseURL: "https://bank.example.test")

        do {
            _ = try await api.login(email: " ", password: "")
            XCTFail("Empty credentials must be rejected")
        } catch let error as EbcAPIError {
            XCTAssertEqual(error, .invalidInput)
        } catch {
            XCTFail("Unexpected error: \(error)")
        }
    }

    func testRejectsCleartextApiEndpointsOutsideLoopback() async {
        let api = EbcAPI(baseURL: "http://bank.example.test")

        do {
            _ = try await api.login(email: "user@example.test", password: "secret")
            XCTFail("Non-local HTTP endpoints must be rejected")
        } catch let error as EbcAPIError {
            XCTAssertEqual(error, .invalidConfiguration)
        } catch {
            XCTFail("Unexpected error: \(error)")
        }
    }

    func testValidatesFeedAtMaximumSupportedSize() throws {
        let accounts = (1...500)
            .map { Self.account(id: Int64($0)) }
            .joined(separator: ",")
        let transactions = (1...500)
            .map {
                Self.transaction(id: Int64($0), accountId: Int64($0))
            }
            .joined(separator: ",")
        let feed = try decodeFeed(
            Self.makeFeed(
                total: "60250.00",
                accounts: "[\(accounts)]",
                transactions: "[\(transactions)]"
            )
        )

        try feed.validate()

        XCTAssertEqual(feed.contas.count, 500)
        XCTAssertEqual(feed.ultimasTransacoes.count, 500)
    }

    private func decodeFeed(_ json: String) throws -> HomeFeed {
        try JSONDecoder().decode(HomeFeed.self, from: Data(json.utf8))
    }

    private static func makeFeed(
        total: String = "120.50",
        accounts: String? = nil,
        transactions: String? = nil,
        generatedAt: String = "2026-12-07T17:30:00Z"
    ) -> String {
        let accountList = accounts ?? "[\(account(id: 101))]"
        let transactionList = transactions
            ?? "[\(transaction(id: 9001, accountId: 101, amount: "12.30"))]"
        return """
        {
          "geradoEm": "\(generatedAt)",
          "saldoTotal": \(total),
          "contas": \(accountList),
          "ultimasTransacoes": \(transactionList)
        }
        """
    }

    private static func account(id: Int64) -> String {
        """
        {
          "contaId": \(id),
          "numero": "123456",
          "agencia": "0001",
          "saldo": 120.50,
          "status": "ATIVA"
        }
        """
    }

    private static func transaction(
        id: Int64 = 9001,
        accountId: Int64 = 101,
        amount: String = "12.30"
    ) -> String {
        """
        {
          "transacaoId": \(id),
          "contaId": \(accountId),
          "valor": \(amount),
          "tipo": "PIX",
          "descricao": "Transferencia recebida",
          "criadaEm": "2026-12-07T10:30:45"
        }
        """
    }
}

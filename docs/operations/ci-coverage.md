# Cobertura do GitHub Actions

Workflow em `.github/workflows/ci.yml`, em push para `main` e pull request:

| Job | Verificação |
| --- | --- |
| `core` | Java 17, Maven `verify` do ledger |
| `python` | Python 3.11, `pytest` em `data-pipelines/conciliacao-py` |
| `api-gateway`, `bff-mobile`, `worker-conciliacao`, `worker-notificacao` | Java 17, Maven `verify` |
| `app-android` | Gradle 8.9, Android SDK 35, `assembleDebug` |
| `app-ios` | `xcodebuild` no iOS Simulator |
| `web-app` | Node 20, `npm run build` |

Não há job próprio para Kafka, Alexandria, AWS S3, Datomic, DynamoDB,
Terraform/IaC, Compose, Python de risco/BFF/workers, SQL, shard-router ou os
testes `npm test`. O build do core agrega fontes selecionadas, mas não executa
automaticamente cada POM/teste isolado. Android CI compila, não chama
`testDebugUnitTest`; iOS compila, não chama `swift test`.

Comandos locais por pasta e limites dessa cobertura estão na
[matriz de arquitetura](../architecture/README.md#verificação-por-pasta-local-e-ci).

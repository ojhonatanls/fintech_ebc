# Autorização e liquidação CARD

O `CardRiskAuthorizationOrchestrator` valida contrato, risco e transições; o
`CardAuthorizationService` consulta o adapter de rede e publica analytics com
digest de risco opcional. Na captura, o core preserva `riskAssessmentDigest` na
transação/captura. O lote diário confere lançamentos, grava itens e publica a
outbox; a conciliação conserva o digest por linha `CARD`.

V26 armazena contestação/idempotência; V27 cria itens PIX/TED; V34 admite CARD
e digests nulos para legado, validando SHA-256 quando presente. O digest aparece
no payload canônico do lote e nas linhas relacionais. O ETL de autorização é
analítico e não substitui a liquidação contábil.

```bash
mvn -f credit-card-domain/pom.xml verify
mvn -f core-banking-domain/ledger-service/core/pom.xml test \
  -DargLine=-Dnet.bytebuddy.experimental=true
python3 -m unittest discover -s data-pipelines
```

O CI verifica o core em Java 17, mas não executa POM isolado de cartões nem a
suíte Python do ETL. Consulte [V34](../database/flyway-v26-v35.md) e a
[matriz de cobertura](../operations/ci-coverage.md).

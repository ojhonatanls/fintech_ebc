# Limitações verificadas do Codespace

Checado em 27/12/2026; outros hosts podem diferir.

| Item | Estado |
| --- | --- |
| Java | 25.0.5; projeto tem alvo 17 |
| Python | 3.14.2; CI fixa 3.11 no job Python |
| Maven, Gradle, npm, Docker Compose CLI | disponíveis |
| `adb`, `sdkmanager`, `ANDROID_HOME` | indisponíveis/não configurado |
| Swift, `psql`, Terraform, AWS CLI | indisponíveis |

Com Java 25, Maven usa `-DargLine=-Dnet.bytebuddy.experimental=true`. CI instala
Android SDK 35 e compila no Ubuntu; iOS usa `xcodebuild` em macOS. Sem `psql`,
migrations e SQL são apenas revisados localmente.

O perfil DynamoDB Local valida versão/replay por chave em processo de teste, não
exactly-once, contenção ou falhas simultâneas de uma tabela distribuída. O store
mantém um snapshot por sessão; TTL é eventual. Consulte [sessões](../flows/session-lifecycle.md).

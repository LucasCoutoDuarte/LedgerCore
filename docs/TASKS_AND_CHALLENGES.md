# Tasks e dificuldades

Registro por marco. As dificuldades listadas ocorreram de fato durante a construção.

## Estado da verificação

Executado localmente em 2026-12-28, com Docker Engine 29.10.2.

| Verificação | Resultado |
| --- | --- |
| `./mvnw clean verify` | `BUILD SUCCESS`: 15 testes unitários e 32 de integração, sem falhas |
| `docker compose --env-file .env.example config --quiet` | Saída 0 |
| `docker compose up --build --wait` | `postgres`, `redis`, `rabbitmq` e `app` saudáveis |
| Exemplos `curl` do README contra a stack | Comportamento igual ao documentado; reconciliação íntegra |
| Workflow do GitHub Actions, com Java 21 (2026-12-29) | [Jobs `verify` e `docker` aprovados](https://github.com/LucasCoutoDuarte/LedgerCore/actions/runs/52528234011) |

## Marco 1: Setup Maven, Flyway e domínio

**Objetivo:** base do projeto e integridade garantida pelo banco.

- **Arquivos-chave:** `pom.xml`, `src/main/resources/db/migration/V1` a `V4`, `account/Account.java`, `ledger/LedgerTransaction.java`, `ledger/LedgerEntry.java`
- **Decisão:** as invariantes ficam no PostgreSQL (triggers e constraints), não só no Java.
- **Teste:** `AccountTest`, `RequestNormalizationTest`, `LedgerImmutabilityIT`

### Dificuldade: sem JDK 21 na máquina

- **Sintoma:** `java -version` mostrava apenas o JRE 1.8, sem compilador.
- **Causa raiz verificada:** nenhum JDK 21 instalado. O único JDK encontrado foi o 25, embutido no Android Studio.
- **Solução adotada:** compilar com o JDK 25 e `java.version=21`, que vira `--release 21`. O bytecode gerado foi conferido: versão 65, a do Java 21.
- **Prevenção:** o CI e o `Dockerfile` fixam o Temurin 21.

## Marco 2: Motor transacional, lock ordenado, idempotência e outbox

**Objetivo:** movimentar dinheiro uma única vez, sem corrida e sem deadlock.

| Task | Arquivos-chave | Decisão | Teste |
| --- | --- | --- | --- |
| Movimentações | `ledger/LedgerService.java` | Um único método grava lançamentos, saldos e evento | `ReversalIT`, `AccountApiIT` |
| Lock ordenado | `account/AccountRepository.java` | Uma consulta com `ORDER BY id FOR UPDATE` | `ConcurrencyIT` |
| Idempotência | `idempotency/IdempotencyService.java`, `InFlightLock.java` | Redis como porteiro, `UNIQUE` como garantia | `IdempotencyIT`, `RequestHasherTest` |
| Outbox e relay | `outbox/OutboxRelay.java`, `MessagingTopology.java` | Publisher confirms e detecção de mensagem sem rota | `OutboxMessagingIT` |
| Consumidor | `statement/StatementDispatchConsumer.java` | Marca e efeitos na mesma transação | `OutboxMessagingIT`, `LedgerEventJsonTest` |

### Desafio: o lock do Hibernate não é `FOR UPDATE`

- **Desafio:** a especificação exige `SELECT ... FOR UPDATE`, e a escolha natural seria `@Lock(PESSIMISTIC_WRITE)`.
- **Causa raiz verificada:** no Hibernate 6.6.53, `PostgreSQLSqlAstTranslator.getForUpdate()` devolve ` for no key update`, conferido no bytecode com `javap`.
- **Solução adotada:** consulta nativa com `FOR UPDATE` explícito.
- **Prevenção:** o motivo está comentado em `AccountRepository.lockAllInIdOrder`.

## Marco 3: Testes de concorrência e integração

**Objetivo:** provar os critérios de aceite contra PostgreSQL, Redis e RabbitMQ reais.

- **Arquivos-chave:** `support/IntegrationTest.java` e as seis suítes `*IT`
- **Decisão:** o ledger não aceita `DELETE` nem `TRUNCATE`, então o banco não é limpo entre testes. Cada teste cria as próprias contas e termina exigindo uma reconciliação íntegra.
- **Teste:** `./mvnw clean verify`

### Dificuldade: deadlock entre o consumidor e as movimentações

- **Sintoma:** na primeira execução com containers reais, `depositsTransfersAndReversalsMixWithoutDeadlock` recebeu um `503` entre os `201`. O log do PostgreSQL mostrava `deadlock detected` (`40P01`).
- **Causa raiz verificada:** as movimentações travavam as contas em ordem de id, mas o consumidor de eventos não. As FKs de `statement_dispatches` fazem cada `INSERT` adquirir `FOR KEY SHARE` na conta, na ordem débito e depois crédito. Com `FOR UPDATE` do outro lado, o ciclo se fecha. O mesmo ciclo foi reproduzido em um PostgreSQL isolado com duas sessões.
- **Solução adotada:** `StatementDispatchConsumer` trava as contas do evento com `ORDER BY id FOR KEY SHARE` antes de inserir. O schema não mudou.
- **Prevenção:** `consumerLocksAccountsInTheSameOrderAsTheLedger` monta o cenário de forma determinística e falhou antes da correção. O teste misto agora roda 5 vezes. O ADR 002 estende a regra a qualquer código que insira linhas com FK para `accounts`.

### Dificuldade: teste de lock falhando pelo motivo errado

- **Sintoma:** a primeira versão do teste determinístico estourou o tempo esperando o consumidor bloquear.
- **Causa raiz verificada:** o Awaitility avalia a condição em outra thread e, portanto, em outra conexão. `pg_backend_pid()` não era o da transação que segurava o lock.
- **Solução adotada:** capturar o pid dentro da transação e passá-lo à consulta.
- **Prevenção:** o teste só foi aceito depois de falhar com `could not obtain lock on row in relation "accounts"`, o erro esperado sem a correção.

### Dificuldade: Docker indisponível

- **Sintoma:** todos os testes de integração falhavam com `Could not find a valid Docker environment`. Depois da instalação, o engine respondia `Docker Desktop is unable to start`.
- **Causa raiz verificada:** não havia Docker nem WSL. Após instalá-los, faltava reiniciar o Windows para ativar a virtualização.
- **Solução adotada:** instalação e reinício. Nesse intervalo, as suítes não foram trocadas por mocks nem por banco em memória, que não teriam revelado o deadlock acima.
- **Prevenção:** o requisito está no README, e `./mvnw test` roda os unitários sem Docker.

## Marco 4: Docker, CI e documentação

**Objetivo:** subir tudo com um comando e validar a cada push.

- **Arquivos-chave:** `Dockerfile`, `docker-compose.yml`, `.env.example`, `.github/workflows/ci.yml`, `README.md`, `docs/adr/`
- **Decisão:** o compose se recusa a subir sem as três senhas, em vez de usar um padrão inseguro. O CI executa os testes e sobe a stack completa.
- **Teste:** stack completa construída e iniciada localmente, com os exemplos do README executados contra ela.

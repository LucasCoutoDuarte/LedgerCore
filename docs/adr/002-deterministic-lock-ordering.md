# ADR 002: Lock pessimista em ordem determinística

**Status:** aceito

## Contexto

Verificar o saldo e debitar precisa ser atômico. Travar as contas na ordem do pedido (origem, depois destino) cria um ciclo quando `A -> B` e `B -> A` ocorrem juntas: o PostgreSQL detecta o deadlock e aborta uma delas.

## Decisão

- Depósitos, transferências e estornos travam as duas contas com uma única consulta: `SELECT * FROM accounts WHERE id IN (...) ORDER BY id FOR UPDATE`.
- A ordem é a do PostgreSQL. `UUID.compareTo` do Java compara com sinal e produziria outra sequência, então a aplicação não ordena nada.
- A consulta é nativa porque o `PESSIMISTIC_WRITE` do Hibernate 6.6 gera `FOR NO KEY UPDATE` no PostgreSQL.
- O estorno trava as contas primeiro e a transação original depois, sempre nessa sequência.
- A regra vale também para quem só insere linhas com FK para `accounts`: o PostgreSQL adquire `FOR KEY SHARE` na conta referenciada, que conflita com `FOR UPDATE`. Por isso o consumidor de eventos trava as contas em ordem de id antes de gravar `statement_dispatches`.
- Nenhuma entidade `Account` é carregada antes do lock, para o Hibernate não devolver um saldo defasado do contexto de persistência.
- O pool do HikariCP tem tamanho fixo (20). Com virtual threads, é ele quem limita a concorrência. A espera por conexão (10 s) somada ao limite da transação (15 s) fica abaixo do TTL do lock de idempotência (60 s).

### Alternativa rejeitada

Lock otimista com `@Version` e novas tentativas. Em contas muito disputadas, a maior parte do trabalho seria descartada e repetida. A coluna `version` permanece como proteção contra gravações feitas fora deste fluxo.

## Consequências

- Não há ciclo de espera entre movimentações, nem entre elas e o consumidor de eventos.
- Todo código novo que referencie mais de uma conta na mesma transação precisa seguir a mesma ordem.
- Movimentações na mesma conta são serializadas. A `CLEARING` é o ponto mais disputado, porque participa de todo depósito da sua moeda; dividi-la em várias contas seria o próximo passo.

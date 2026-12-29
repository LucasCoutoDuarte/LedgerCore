# ADR 001: Partidas dobradas com ledger imutável

**Status:** aceito

## Contexto

Um saldo isolado não explica como chegou ao valor atual. É preciso reconstruí-lo a partir do histórico e ter garantia de que o histórico não mudou.

## Decisão

- Cada transação grava exatamente um débito e um crédito de mesmo valor em `ledger_entries`.
- O ledger usa a ótica do passivo da instituição: `saldo = créditos - débitos`. A contrapartida de um depósito é a conta `CLEARING` da moeda, a única que pode ficar negativa.
- `accounts.balance` é uma projeção mantida na mesma transação, para leitura e validação rápidas. `GET /api/v1/ledger/reconcile` confere essa projeção contra os lançamentos.
- As regras ficam no banco, além do código (`V1` e `V2` das migrations):
  - triggers rejeitam `UPDATE`, `DELETE` e `TRUNCATE` em `ledger_entries`;
  - um constraint trigger `DEFERRABLE` confere débito = crédito no commit;
  - `CHECK` impede saldo negativo em contas de cliente.
- Corrigir é estornar: uma transação `REVERSAL` com as pernas invertidas. A original só muda de `COMPLETED` para `REVERSED`.
- Um estorno não pode ser estornado. Também falha se quem recebeu não tiver mais saldo, porque o sistema não cria saldo negativo para cliente.

## Consequências

- O histórico é auditável, e um erro na aplicação não consegue gravar uma transação desbalanceada.
- O balanceamento custa uma consulta indexada por lançamento no commit.
- A tabela só cresce. Particionamento e fechamento por período ficam para quando houver volume.
- O dono da tabela ainda pode desabilitar triggers. Em produção, a aplicação deve usar um usuário diferente do que executa as migrations; aqui os dois são o mesmo.

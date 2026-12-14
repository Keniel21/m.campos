# Contas a pagar e a receber

Terceira entrega do plano financeiro. Fica no menu **Financeiro → Contas a pagar / receber**, preservando Estoque, Clientes / Lojas e Financeiro. A **Visão operacional** existente continua calculando compras, vendas, despesas e lucro pelas datas dos cadastros. Ela não é o extrato bancário.

## Antes de usar

Definir com a loja a data de início e cadastrar os nomes das contas financeiras e seus saldos no início daquele dia. Não informar agência, número de conta ou senha. Nenhuma dessas informações é inventada pela migração. Depois do primeiro cadastro financeiro, a data de início fica bloqueada para preservar o sentido dos saldos.

Não há migração automática de vendas antigas para recebimentos nem de despesas para pagamentos. Contas antigas ainda em aberto podem ser cadastradas explicitamente, vinculadas à sua origem, mesmo com vencimento anterior ao início do controle. As baixas só podem usar datas entre o início do controle e o dia atual em Brasília.

## Operação

- Cadastrar uma obrigação a pagar ou receber com descrição, pagador/favorecido, total e vencimentos mensais. Os centavos restantes ficam na última parcela; o total é preservado.
- Vincular opcionalmente à compra, venda ou despesa já cadastrada. O total deve coincidir com a origem. Uma origem não pode ter dois conjuntos ativos de contas. Cadastro avulso não cria despesa operacional nem altera lucro de veículo.
- Registrar cada pagamento ou recebimento efetivo indicando conta financeira, valor, data e forma. É permitido liquidar parcialmente e em contas diferentes. O saldo devedor é calculado pelo servidor. Duplo envio da mesma baixa é idempotente; pagamentos concorrentes não podem ultrapassar o saldo.
- Usar **Ver baixas e estornos** para conferir os pagamentos. Estorno exige data e motivo, reabre o valor correspondente e compensa o movimento da conta. Não apaga o pagamento original. Só é possível cancelar uma obrigação após estornar todas as suas baixas ativas. Cancelamentos também exigem motivo.
- Filtrar por tipo, situação e período de vencimento. As páginas têm até 50 contas. Contas financeiras desativadas permanecem no histórico e deixam de aceitar novas baixas.

Uma compra, venda ou despesa com obrigações ativas não pode mudar silenciosamente de valor, data ou vínculo relevante. Primeiro estornar baixas e cancelar as obrigações que precisam ser refeitas. Cadastros com obrigações financeiras, inclusive canceladas, não são apagados fisicamente para preservar os vínculos. Mover um veículo para a lixeira não cancela suas obrigações nem movimenta dinheiro.

## Saldos, auditoria e limites

Saldo registrado da conta = saldo inicial + recebimentos efetivos − pagamentos efetivos − recebimentos estornados + pagamentos estornados. Valores a receber não são saldo disponível. A nova área não inicia transferências, boletos ou pagamentos bancários; registra o que a loja informa ter ocorrido.

Os registros possuem campos tipados e restrições próprias, separados dos JSON de cadastros antigos. Alterações são auditadas pelo banco, com o usuário autenticado e na mesma transação. Baixas não podem ser editadas nem apagadas; correções usam estorno. O histórico inclui configuração, contas financeiras, obrigações, baixas e estornos.

Esta entrega ainda não faz conciliação bancária, fechamento imutável, emissão fiscal nem integração com bancos. Não converte automaticamente troca de veículos em dinheiro. A forma de registrar trocas, créditos da financeira, cheques e saldos anteriores deve ser confirmada com a loja antes da operação real. Não simular recebimento bancário de um veículo recebido na troca.

## Publicação

Executar a migração aditiva `V5__payables_receivables.sql` por Flyway com a conexão direta de manutenção. Conceder ao usuário de execução SELECT, INSERT e UPDATE somente nas quatro tabelas `finance_settings`, `finance_accounts`, `finance_titles`, `finance_settlements`; USAGE e SELECT nas três sequências de identidade dessas tabelas. Não conceder DELETE, TRUNCATE ou DDL. O histórico continua com SELECT apenas e recebe eventos por função de trigger com privilégios do proprietário.

Validar primeiro em PostgreSQL isolado, com pagamentos parciais, concorrência, estornos, cancelamentos, centavos, bloqueios de origem, autenticação e CSRF. Na homologação, manter a configuração vazia até a definição dos dados iniciais. Não alterar a produção nem copiar seus dados antes de aprovação.

O backup completo do banco inclui as novas tabelas, sequências, funções, índices e triggers. A restauração e os testes de pagamentos devem ocorrer em ambiente isolado. Registros financeiros não podem ser apagados pelo produto; uma massa de teste deve ser identificada e permanecer separada da operação real.

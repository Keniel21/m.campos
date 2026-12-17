# Histórico de alterações

Segunda entrega do plano financeiro, inicialmente apenas em homologação. Não há reconstrução de autoria ou datas anteriores à instalação da migração V4.

## Consulta

Os três menus existentes possuem o botão **Histórico de alterações**. Na ficha, **Histórico** restringe a consulta ao veículo e aos vínculos atuais e anteriores. O painel permite filtrar por cadastro e período, com horários de Brasília e páginas de 50 eventos. O histórico é somente para consulta: não restaura valores nem substitui a lixeira, os backups ou um estorno financeiro.

São registrados criação, alterações efetivas, exclusão, ida à lixeira e restauração. A alteração de uma venda e seus efeitos na ficha ficam na mesma transação. Exclusões de despesas e vendas não apagam seus eventos. Gravações sem mudança dos campos acompanhados e consultas não geram eventos.

## Segurança e limites

O banco captura os eventos por trigger, dentro da mesma transação da alteração. Se a transação falhar, o evento também é desfeito. O backend informa o usuário autenticado por configuração local à transação, sem aceitar autoria do JSON enviado pelo navegador. Operações locais sem login aparecem como **Operador local / sistema**. Escritas SQL de manutenção sem essa configuração aparecem como **Banco de dados: usuário do banco**. Usuários compartilhando a mesma conta não podem ser distinguidos.

Há uma lista explícita de campos de negócio acompanhados. Senhas, tokens, URLs de arquivo e conteúdos de PDF/fotos não são copiados. Alterações de fotos guardam apenas uma identificação por hash; anexos guardam nome, tipo, tamanho e hash. Campos novos precisam ser adicionados à lista por uma nova migração. Dados pessoais de clientes presentes nos campos acompanhados ficam disponíveis apenas após login, como os demais dados do sistema.

Os vínculos guardam identificadores permanentes; opções de catálogo preservam seus códigos, e renomear uma opção gera um evento separado. O histórico não substitui uma versão contábil de fechamento mensal e não registra tentativas de acesso ou login.

## Migração e publicação

1. Validar os testes com PostgreSQL e a migração versionada `V4__change_history.sql`.
2. Executar Flyway com a conexão direta de manutenção no banco de homologação. A migração é aditiva, não altera os cadastros existentes. Usar a conexão de manutenção, nunca conceder DDL à aplicação.
3. Conceder **somente SELECT** em `public.crm_change_history` ao usuário de execução da homologação. Não conceder INSERT, UPDATE, DELETE, TRUNCATE nem acesso à sequência da tabela de histórico. A função de captura executa com os privilégios do dono da migração e possui `search_path` fixo.
4. Publicar o backend e os arquivos da interface juntos. Validar autenticação, consulta paginada, gravação e rollback, preservação dos cadastros e exportações existentes.
5. Validar com a dona da loja antes de repetir os passos no ambiente de produção. Não copiar dados de homologação para produção.

O backup completo por `pg_dump` já inclui a nova tabela, seus índices, funções e trigger. Restaurações de backup podem executar os triggers conforme as opções de restauração e devem ser feitas em ambiente isolado. A retenção deve acompanhar a política de backups; não há limpeza automática de eventos nesta entrega. Administradores do banco continuam capazes de administrar a tabela, mas a aplicação não oferece edição ou exclusão de histórico.

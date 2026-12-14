package br.com.mcampos.crm;

import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Obligations and actual cash movements are separate from vehicle profitability. */
@Service @Transactional
class PaymentLedger {
    private final JdbcTemplate jdbc; private final ChangeActor actor; private final DesktopService desktop;
    PaymentLedger(JdbcTemplate jdbc,ChangeActor actor,DesktopService desktop){this.jdbc=jdbc;this.actor=actor;this.desktop=desktop;}
    static final Set<String> MODULES=Set.of("finance_settings","finance_accounts","finance_titles","finance_settlements");
    record AccountRequest(String name,BigDecimal openingBalance){}
    record TitleRequest(String direction,String description,String counterparty,BigDecimal amount,List<String> dueDates,String sourceModule,Long sourceId,Long vehicleId,String requestKey){}
    record SettlementRequest(String accountId,BigDecimal amount,String date,String method,String note,String requestKey){}
    record ReverseRequest(String date,String reason){}
    static UUID id(String raw){try{return UUID.fromString(raw);}catch(Exception e){throw CrmService.bad("Identificador inválido.");}}
    static String text(String raw,int max,String label){String value=raw==null?"":raw.trim();if(value.isBlank()||value.length()>max)throw CrmService.bad("Informe "+label+" (até "+max+" caracteres).");return value;}
    static BigDecimal money(BigDecimal raw,boolean signed){if(raw==null||raw.scale()>2||raw.precision()-raw.scale()>14||(!signed&&raw.signum()<=0))throw CrmService.bad("Informe um valor válido com até duas casas decimais.");return raw.setScale(2);}
    static LocalDate today(){return LocalDate.now(ZoneId.of("America/Sao_Paulo"));}
    LocalDate start(){var rows=jdbc.queryForList("select start_date from finance_settings where id=1",LocalDate.class);if(rows.isEmpty())throw CrmService.bad("Configure primeiro a data de início do controle financeiro.");return rows.getFirst();}
    LocalDate movementDate(String raw){LocalDate date=ChangeHistoryController.date(raw);if(date==null||date.isBefore(start())||date.isAfter(today()))throw CrmService.bad("A data da baixa deve estar entre o início do controle e hoje.");return date;}
    public void configure(String date){actor.bind();LocalDate from=ChangeHistoryController.date(date);if(from==null||from.isAfter(today()))throw CrmService.bad("Informe uma data de início até hoje.");
        jdbc.execute("select pg_advisory_xact_lock(1296253262)");
        if(jdbc.queryForObject("select count(*) from finance_accounts",Long.class)>0||jdbc.queryForObject("select count(*) from finance_titles",Long.class)>0)throw CrmService.bad("A data de início não pode mudar após o primeiro cadastro financeiro.");
        jdbc.update("insert into finance_settings(id,start_date) values(1,?) on conflict(id) do update set start_date=excluded.start_date",from);
    }
    public String account(AccountRequest req){actor.bind();start();String name=text(req.name(),100,"o nome da conta");BigDecimal opening=money(req.openingBalance(),true);
        jdbc.execute("select pg_advisory_xact_lock(1296253262)");
        if(jdbc.queryForObject("select count(*) from finance_accounts where lower(trim(name))=lower(?)",Long.class,name)>0)throw CrmService.bad("Já existe uma conta com esse nome.");
        UUID key=UUID.randomUUID();jdbc.update("insert into finance_accounts(id,name,opening_balance) values(?,?,?)",key,name,opening);return key.toString();
    }
    public void accountActive(String raw,boolean active){actor.bind();if(jdbc.update("update finance_accounts set active=? where id=?",active,id(raw))==0)throw CrmService.bad("Conta não encontrada.");}
    public List<String> create(TitleRequest req){actor.bind();jdbc.execute("select pg_advisory_xact_lock(1296253262)");start();UUID group=id(req.requestKey());
        var existing=jdbc.queryForList("select * from finance_titles where group_id=? order by installment_number",group);
        if(!existing.isEmpty()){
            String requestedSource=req.sourceModule()==null||req.sourceModule().isBlank()?null:req.sourceModule();
            String requestedSourceId=requestedSource==null?null:req.sourceId()==null?"missing":desktop.resolve(requestedSource,req.sourceId()).getId();
            String requestedVehicle=req.vehicleId()==null?null:desktop.resolve("estoque",req.vehicleId()).getId();
            boolean same=req.amount()!=null&&req.dueDates()!=null&&req.dueDates().size()==existing.size()&&req.amount().compareTo(existing.stream().map(r->(BigDecimal)r.get("amount")).reduce(BigDecimal.ZERO,BigDecimal::add))==0;
            for(int i=0;same&&i<existing.size();i++){var row=existing.get(i);same=Objects.equals(req.direction(),row.get("direction"))&&Objects.toString(req.description(),"").trim().equals(row.get("description"))&&Objects.toString(req.counterparty(),"").trim().equals(row.get("counterparty"))&&Objects.equals(req.dueDates().get(i),row.get("due_date").toString())&&Objects.equals(requestedSource,row.get("source_module"))&&Objects.equals(requestedSourceId,row.get("source_id"))&&(requestedVehicle==null&&requestedSource!=null||Objects.equals(requestedVehicle,row.get("vehicle_id")));}
            if(!same)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Essa solicitação já foi usada para outras parcelas. Atualize a página antes de cadastrar outra conta.");
            return existing.stream().map(r->r.get("id").toString()).toList();
        }
        if(!Set.of("payable","receivable").contains(Objects.toString(req.direction(),"")))throw CrmService.bad("Selecione pagar ou receber.");
        String description=text(req.description(),200,"a descrição"),counterparty=text(req.counterparty(),200,"o pagador ou favorecido");
        BigDecimal total=money(req.amount(),false);if(req.dueDates()==null||req.dueDates().isEmpty()||req.dueDates().size()>120)throw CrmService.bad("Informe de 1 a 120 vencimentos.");
        var dates=req.dueDates().stream().map(ChangeHistoryController::date).toList();for(int i=0;i<dates.size();i++)if(dates.get(i)==null||(i>0&&dates.get(i).isBefore(dates.get(i-1))))throw CrmService.bad("Informe vencimentos válidos em ordem crescente.");
        String source=null,sourceModule=null,vehicle=req.vehicleId()==null?null:desktop.resolve("estoque",req.vehicleId()).getId();
        if(vehicle!=null&&desktop.resolve("estoque",req.vehicleId()).getPayload().containsKey("trashedAt"))throw CrmService.bad("Restaure o veículo antes de criar contas vinculadas.");
        if(req.sourceModule()!=null&&!req.sourceModule().isBlank()){
            if(!Set.of("estoque","vendas","despesas").contains(req.sourceModule())||req.sourceId()==null)throw CrmService.bad("Origem inválida.");
            var record=desktop.resolve(req.sourceModule(),req.sourceId());source=record.getId();sourceModule=record.getModule();
            jdbc.queryForObject("select id from crm_records where id=? for update",String.class,source);
            // Reload after acquiring the source lock; no stale value from a concurrent sale edit.
            var payload=jdbc.queryForObject("select payload::text from crm_records where id=?",String.class,source);
            Map<String,Object> data;try{data=new com.fasterxml.jackson.databind.ObjectMapper().readValue(payload,new com.fasterxml.jackson.core.type.TypeReference<>(){});}catch(Exception e){throw new IllegalStateException(e);}
            BigDecimal expected=VehicleFinance.amount(sourceModule.equals("estoque")?VehicleFinance.field(data,"buyPrice","buy_price"):sourceModule.equals("vendas")?VehicleFinance.field(data,"sellPrice","sell_price"):data.get("val"));
            if(expected==null||expected.compareTo(total)!=0)throw CrmService.bad("O total das parcelas deve corresponder ao valor cadastrado na origem.");
            if((sourceModule.equals("vendas"))!=req.direction().equals("receivable"))throw CrmService.bad("Vendas geram contas a receber; compras e despesas geram contas a pagar.");
            if(jdbc.queryForObject("select count(*) from finance_titles where source_id=? and cancelled_at is null",Long.class,source)>0)throw CrmService.bad("Essa origem já possui contas ativas. Consulte-as antes de cadastrar novamente.");
            String sourceVehicle=sourceModule.equals("estoque")?source:jdbc.queryForObject("select vehicle_id from crm_records where id=?",String.class,source);
            if(vehicle!=null&&!vehicle.equals(sourceVehicle))throw CrmService.bad("O veículo não corresponde à origem selecionada.");vehicle=sourceVehicle;
            if(vehicle!=null&&jdbc.queryForObject("select jsonb_exists(payload,'trashedAt') from crm_records where id=?",Boolean.class,vehicle))throw CrmService.bad("Restaure o veículo antes de criar contas vinculadas.");
        }else if(req.sourceId()!=null)throw CrmService.bad("Informe o tipo de origem.");
        BigDecimal each=total.divide(BigDecimal.valueOf(dates.size()),2,RoundingMode.DOWN);if(each.signum()<=0)throw CrmService.bad("Valor insuficiente para dividir nas parcelas.");
        var keys=new ArrayList<String>();
        for(int i=0;i<dates.size();i++){UUID key=UUID.randomUUID();BigDecimal amount=i==dates.size()-1?total.subtract(each.multiply(BigDecimal.valueOf(i))):each;
            jdbc.update("insert into finance_titles(id,group_id,direction,description,counterparty,amount,due_date,installment_number,installment_count,source_module,source_id,vehicle_id) values(?,?,?,?,?,?,?,?,?,?,?,?)",key,group,req.direction(),description,counterparty,amount,dates.get(i),i+1,dates.size(),sourceModule,source,vehicle);keys.add(key.toString());}
        return keys;
    }
    Map<String,Object> title(UUID key){var rows=jdbc.queryForList("select * from finance_titles where id=? for update",key);if(rows.isEmpty())throw CrmService.bad("Conta não encontrada.");return rows.getFirst();}
    BigDecimal paid(UUID title){return jdbc.queryForObject("select coalesce(sum(amount),0) from finance_settlements where title_id=? and reversed_at is null",BigDecimal.class,title);}
    public String settle(String raw,SettlementRequest req){actor.bind();UUID titleId=id(raw),requestKey=id(req.requestKey()),accountId=id(req.accountId());BigDecimal amount=money(req.amount(),false);LocalDate date=movementDate(req.date());String method=text(req.method(),100,"a forma de pagamento");String note=req.note()==null?"":req.note().trim();if(note.length()>500)throw CrmService.bad("Use até 500 caracteres nas observações.");
        var title=title(titleId);
        var prior=jdbc.queryForList("select * from finance_settlements where request_key=?",requestKey);
        if(!prior.isEmpty()){var p=prior.getFirst();if(!titleId.equals(p.get("title_id"))||!accountId.equals(p.get("account_id"))||amount.compareTo((BigDecimal)p.get("amount"))!=0||!date.equals(((java.sql.Date)p.get("paid_on")).toLocalDate())||!method.equals(p.get("method"))||!note.equals(p.get("note")))throw CrmService.bad("Essa solicitação já foi usada para outra baixa.");return p.get("id").toString();}
        if(title.get("cancelled_at")!=null)throw CrmService.bad("Conta cancelada não pode receber baixa.");
        var accounts=jdbc.queryForList("select id from finance_accounts where id=? and active=true for share",accountId);if(accounts.isEmpty())throw CrmService.bad("Selecione uma conta financeira ativa.");
        if(amount.compareTo(((BigDecimal)title.get("amount")).subtract(paid(titleId)))>0)throw CrmService.bad("A baixa ultrapassa o saldo em aberto.");
        UUID key=UUID.randomUUID();jdbc.update("insert into finance_settlements(id,title_id,account_id,amount,paid_on,method,note,request_key) values(?,?,?,?,?,?,?,?)",key,titleId,accountId,amount,date,method,note,requestKey);return key.toString();
    }
    public void reverse(String raw,ReverseRequest req){actor.bind();UUID key=id(raw);var links=jdbc.queryForList("select title_id from finance_settlements where id=?",key);if(links.isEmpty())throw CrmService.bad("Baixa não encontrada.");title((UUID)links.getFirst().get("title_id"));
        var payment=jdbc.queryForMap("select * from finance_settlements where id=? for update",key);if(payment.get("reversed_at")!=null)throw CrmService.bad("Essa baixa já foi estornada.");
        LocalDate date=movementDate(req.date());if(date.isBefore(((java.sql.Date)payment.get("paid_on")).toLocalDate()))throw CrmService.bad("O estorno não pode ser anterior à baixa.");
        jdbc.update("update finance_settlements set reversed_at=clock_timestamp(),reversal_on=?,reversal_reason=? where id=?",date,text(req.reason(),500,"o motivo do estorno"),key);
    }
    public void cancel(String raw,String reason){actor.bind();UUID key=id(raw);var title=title(key);if(title.get("cancelled_at")!=null)throw CrmService.bad("Essa conta já está cancelada.");if(paid(key).signum()>0)throw CrmService.bad("Estorne as baixas ativas antes de cancelar a conta.");
        jdbc.update("update finance_titles set cancelled_at=clock_timestamp(),cancellation_reason=? where id=?",text(reason,500,"o motivo do cancelamento"),key);
    }
    @Transactional(readOnly=true) public Map<String,Object> read(String direction,String status,String from,String to,String before){
        LocalDate dateFrom=ChangeHistoryController.date(from),dateTo=ChangeHistoryController.date(to);if(dateFrom!=null&&dateTo!=null&&dateFrom.isAfter(dateTo))throw CrmService.bad("Período inválido.");
        var conditions=new ArrayList<String>();var args=new ArrayList<Object>();
        if(direction!=null&&!direction.isBlank()){if(!Set.of("payable","receivable").contains(direction))throw CrmService.bad("Tipo inválido.");conditions.add("t.direction=?");args.add(direction);}
        if(dateFrom!=null){conditions.add("t.due_date>=?");args.add(dateFrom);}if(dateTo!=null){conditions.add("t.due_date<=?");args.add(dateTo);}
        String paid="coalesce((select sum(s.amount) from finance_settlements s where s.title_id=t.id and s.reversed_at is null),0)";
        if(status==null||status.isBlank()||status.equals("open"))conditions.add("t.cancelled_at is null and t.amount>"+paid);
        else if(status.equals("paid"))conditions.add("t.cancelled_at is null and t.amount="+paid);
        else if(status.equals("cancelled"))conditions.add("t.cancelled_at is not null");else if(!status.equals("all"))throw CrmService.bad("Situação inválida.");
        String where=conditions.isEmpty()?"":" where "+String.join(" and ",conditions);
        var totals=jdbc.queryForList("select direction,coalesce(sum(amount-settled),0) as outstanding from (select t.direction,t.amount,"+paid+" as settled from finance_titles t"+where+") q group by direction",args.toArray());
        if(before!=null&&!before.isBlank()){try{conditions.add("t.public_id<?");args.add(Long.parseLong(before));}catch(Exception e){throw CrmService.bad("Página inválida.");}}
        where=conditions.isEmpty()?"":" where "+String.join(" and ",conditions);
        var titles=jdbc.queryForList("select t.id::text,t.public_id::text,t.direction,t.description,t.counterparty,t.amount,t.due_date,t.installment_number,t.installment_count,t.cancelled_at,t.cancellation_reason,t.source_module,"+paid+" as settled from finance_titles t"+where+" order by t.public_id desc limit 51",args.toArray());
        boolean more=titles.size()>50;if(more)titles=new ArrayList<>(titles.subList(0,50));
        var accounts=jdbc.queryForList("select a.id::text,a.name,a.opening_balance,a.active,a.opening_balance+coalesce((select sum(case when t.direction='receivable' then s.amount else -s.amount end) from finance_settlements s join finance_titles t on t.id=s.title_id where s.account_id=a.id),0)-coalesce((select sum(case when t.direction='receivable' then s.amount else -s.amount end) from finance_settlements s join finance_titles t on t.id=s.title_id where s.account_id=a.id and s.reversed_at is not null),0) as balance from finance_accounts a order by a.name");
        var settings=jdbc.queryForList("select start_date from finance_settings where id=1",LocalDate.class);
        var result=new LinkedHashMap<String,Object>();result.put("startDate",settings.isEmpty()?null:settings.getFirst());result.put("accounts",accounts);result.put("titles",titles);result.put("totals",totals);result.put("next",more?titles.getLast().get("public_id"):null);result.put("today",today());return result;
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> settlements(String raw){return jdbc.queryForList("select s.id::text,a.name as account,s.amount,s.paid_on,s.method,s.note,s.reversed_at,s.reversal_on,s.reversal_reason from finance_settlements s join finance_accounts a on a.id=s.account_id where s.title_id=? order by s.created_at desc",id(raw));}
}

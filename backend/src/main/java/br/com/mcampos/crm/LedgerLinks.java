package br.com.mcampos.crm;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component
class LedgerLinks {
 private final JdbcTemplate jdbc;
 LedgerLinks(JdbcTemplate jdbc){this.jdbc=jdbc;}
 void check(CrmRecord record,Map<String,Object> input,boolean deleting){
  String module=record.getModule();if(!Set.of("estoque","vendas","despesas").contains(module))return;
  jdbc.queryForObject("select id from crm_records where id=? for update",String.class,record.getId());
  long count=jdbc.queryForObject("select count(*) from finance_titles where source_id=?"+(deleting?"":" and cancelled_at is null"),Long.class,record.getId());if(count==0)return;
  if(deleting)throw CrmService.bad("Há contas financeiras vinculadas. Preserve este registro para manter o histórico financeiro.");
  var normalized=new LinkedHashMap<>(input);
  var aliases=Map.of("buyPrice","buy_price","sellPrice","sell_price","purchaseDate","purchase_date","carId","car_id");
  aliases.forEach((canonical,legacy)->{if(!normalized.containsKey(canonical)&&normalized.containsKey(legacy))normalized.put(canonical,normalized.get(legacy));});
  var keys=module.equals("estoque")?List.of("buyPrice","purchaseDate"):module.equals("vendas")?List.of("sellPrice","date"):List.of("val","date","carId");
  for(String key:keys){if(!normalized.containsKey(key))continue;Object before=record.getPayload().get(key),after=normalized.get(key);if(before==null&&aliases.containsKey(key))before=record.getPayload().get(aliases.get(key));if(key.equals("carId")&&record.getVehicle()!=null)before=record.getVehicle().getId();boolean equal=Objects.equals(before,after);
   if(Set.of("buyPrice","sellPrice","val").contains(key)){var left=VehicleFinance.amount(before);var right=VehicleFinance.amount(after);equal=Objects.equals(left,right);}
   if(!equal)throw CrmService.bad("Este lançamento possui contas financeiras ativas. Estorne as baixas e cancele as contas vinculadas antes de alterar valor, data ou vínculo.");
  }
 }
}

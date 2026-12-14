package br.com.mcampos.crm;

import java.time.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController @Profile({"desktop","web"})
@RequestMapping("/api/desktop/crm/history")
class ChangeHistoryController {
    private final JdbcTemplate jdbc;
    private final DesktopService desktop;
    private final ObjectMapper mapper;
    ChangeHistoryController(JdbcTemplate jdbc,DesktopService desktop,ObjectMapper mapper) {this.jdbc=jdbc;this.desktop=desktop;this.mapper=mapper;}
    @GetMapping @Transactional(readOnly=true)
    ResponseEntity<?> read(@RequestParam(required=false) String module,@RequestParam(required=false) Long vehicleId,
        @RequestParam(required=false) String start,@RequestParam(required=false) String end,@RequestParam(required=false) Long before) {
        var conditions=new ArrayList<String>();var args=new ArrayList<Object>();
        if(module!=null&&!module.isBlank()){if(!CrmService.MODULES.contains(module)&&!PaymentLedger.MODULES.contains(module))throw CrmService.bad("Cadastro inválido.");conditions.add("module=?");args.add(module);}
        if(vehicleId!=null){String uuid=desktop.resolve("estoque",vehicleId).getId();conditions.add("(vehicle_id=? or previous_vehicle_id=?)");args.add(uuid);args.add(uuid);}
        LocalDate from=date(start),to=date(end);
        if(from!=null&&to!=null&&from.isAfter(to))throw CrmService.bad("Período inválido.");
        var zone=ZoneId.of("America/Sao_Paulo");
        if(from!=null){conditions.add("occurred_at>=?");args.add(java.sql.Timestamp.from(from.atStartOfDay(zone).toInstant()));}
        if(to!=null){conditions.add("occurred_at<?");args.add(java.sql.Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()));}
        if(before!=null){if(before<=0)throw CrmService.bad("Página inválida.");conditions.add("id<?");args.add(before);}
        String sql="select id,occurred_at,actor,transaction_id,module,record_alias,record_label,action,changes from crm_change_history"+(conditions.isEmpty()?"":" where "+String.join(" and ",conditions))+" order by id desc limit 51";
        var rows=jdbc.query(sql,(rs,n)->{
            var row=new LinkedHashMap<String,Object>();row.put("id",rs.getString("id"));row.put("occurredAt",rs.getTimestamp("occurred_at").toInstant().toString());
            row.put("actor",rs.getString("actor"));row.put("transactionId",rs.getString("transaction_id"));row.put("module",rs.getString("module"));
            row.put("recordId",rs.getString("record_alias"));row.put("label",rs.getString("record_label"));row.put("action",rs.getString("action"));
            try{row.put("changes",mapper.readTree(rs.getString("changes")));}catch(Exception e){throw new IllegalStateException("Invalid history JSON",e);}return row;
        },args.toArray());
        boolean more=rows.size()>50;if(more)rows=new ArrayList<>(rows.subList(0,50));
        var result=new LinkedHashMap<String,Object>();result.put("items",rows);result.put("next",more?rows.getLast().get("id"):null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
    static LocalDate date(String value){if(value==null||value.isBlank())return null;try{return LocalDate.parse(value);}catch(Exception e){throw CrmService.bad("Data inválida.");}}
}

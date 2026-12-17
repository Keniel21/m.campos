package br.com.mcampos.crm;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Human decisions are append-only CRM records, separate from monetary sale data. */
@Service
@Transactional
class SaleAttributionService {
    static final String REVIEWS = "capture_reviews";
    private final RecordRepository records;
    private final ChangeActor actor;
    SaleAttributionService(RecordRepository records, ChangeActor actor) { this.records=records; this.actor=actor; }

    static String value(Map<String,Object> p, String... keys) {
        for (String key: keys) { String v=Objects.toString(p.get(key),"").trim(); if(!v.isBlank()) return v; }
        return "";
    }
    static String digits(String text) { return text.replaceAll("[^0-9]",""); }
    static String document(String text) {
        String n=digits(text);
        return (n.length()==11||n.length()==14)&&!n.matches("([0-9])\\1+") ? n : "";
    }
    static String telephone(String text) {
        String n=digits(text);
        if(n.startsWith("55")&&(n.length()==12||n.length()==13)) n=n.substring(2);
        return n.length()>=10&&n.length()<=15&&!n.matches("([0-9])\\1+")?n:"";
    }
    static String name(String text) {
        return Normalizer.normalize(text,Normalizer.Form.NFD).replaceAll("\\p{M}","")
            .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+"," ").trim().replaceAll(" +"," ");
    }
    static List<String> reasons(CrmRecord sale, CrmRecord lead) {
        String sd=document(value(sale.payload,"clientDocument","client_document"));
        String ld=document(value(lead.payload,"clientDocument","document","cpf","cnpj"));
        if(!sd.isBlank()&&!ld.isBlank()&&!sd.equals(ld)) return List.of();
        var reasons=new ArrayList<String>();
        if(!sd.isBlank()&&sd.equals(ld)) reasons.add("CPF/CNPJ coincidente");
        String sp=telephone(value(sale.payload,"clientPhone","client_phone"));
        if(!sp.isBlank()&&sp.equals(telephone(value(lead.payload,"phone")))) reasons.add("Telefone coincidente");
        String sn=name(value(sale.payload,"client")), ln=name(value(lead.payload,"name"));
        if(sn.length()>=6&&sn.contains(" ")&&sn.equals(ln)) reasons.add("Nome completo coincidente — conferir identidade");
        // A shared vehicle alone is deliberately not a matching criterion.
        return reasons;
    }
    static String hash(String... parts) {
        try { var digest=MessageDigest.getInstance("SHA-256");
            for(String s:parts){byte[] bytes=s.getBytes(StandardCharsets.UTF_8);digest.update((bytes.length+":").getBytes(StandardCharsets.UTF_8));digest.update(bytes);}
            return HexFormat.of().formatHex(digest.digest());
        } catch(Exception e){throw new IllegalStateException(e);}
    }
    static String saleFingerprint(CrmRecord s) {
        return hash(s.id,name(value(s.payload,"client")),document(value(s.payload,"clientDocument","client_document")),
            telephone(value(s.payload,"clientPhone","client_phone")),s.getVehicle()==null?"":s.getVehicle().getId(),
            value(s.payload,"date"),amount(value(s.payload,"sellPrice","sell_price")));
    }
    static String amount(String value) { try { return new BigDecimal(value).stripTrailingZeros().toPlainString(); } catch(Exception e){return value;} }
    static String leadFingerprint(CrmRecord l) {
        return hash(l.id,name(value(l.payload,"name")),telephone(value(l.payload,"phone")),
            document(value(l.payload,"clientDocument","document","cpf","cnpj")),value(l.payload,"origin"),
            value(l.payload,"createdAt"),l.getVehicle()==null?"":l.getVehicle().getId());
    }
    static boolean differentVehicle(CrmRecord sale,CrmRecord lead) {
        return lead.getVehicle()!=null&&(sale.getVehicle()==null||!lead.getVehicle().getId().equals(sale.getVehicle().getId()));
    }
    static boolean registeredLater(CrmRecord sale,CrmRecord lead) {
        try { return Instant.parse(value(lead.payload,"createdAt")).atZone(ZoneId.of("America/Sao_Paulo")).toLocalDate()
            .isAfter(LocalDate.parse(value(sale.payload,"date"))); } catch(Exception e){return false;}
    }
    CrmRecord sale(String ref, boolean lock) {
        Optional<CrmRecord> found;
        if(ref.matches("[0-9]+")) { long id;try{id=Long.parseLong(ref);}catch(Exception e){throw CrmService.bad("Venda inválida.");}
            found=id<10000000000000L?records.findByModuleAndLegacyId("vendas",ref):records.findByModuleAndPublicId("vendas",id);
        } else found=records.findById(ref);
        var row=found.filter(r->r.module.equals("vendas")).orElseThrow(()->CrmService.bad("Venda não encontrada ou excluída."));
        return lock?records.findOneById(row.id).orElseThrow(()->CrmService.bad("Venda não encontrada.")):row;
    }
    Map<String,Object> option(CrmRecord sale,CrmRecord lead) {
        return Map.of("id",lead.id,"version",lead.version,"name",value(lead.payload,"name"),"phone",value(lead.payload,"phone"),
            "origin",value(lead.payload,"origin"),"reasons",reasons(sale,lead),"differentVehicle",differentVehicle(sale,lead),
            "registeredLater",registeredLater(sale,lead));
    }
    CrmRecord latest(String saleId,List<CrmRecord> reviews) {
        return reviews.stream().filter(r->saleId.equals(r.payload.get("saleId")))
            .max(Comparator.comparing((CrmRecord r)->value(r.payload,"at")).thenComparing(r->r.id)).orElse(null);
    }
    Map<String,Object> row(CrmRecord sale,List<CrmRecord> leads,List<CrmRecord> reviews,boolean details) {
        var linked=leads.stream().filter(l->sale.id.equals(l.payload.get("saleId"))).toList();
        var review=latest(sale.id,reviews);String state="pendente";
        if(review!=null&&saleFingerprint(sale).equals(review.payload.get("saleFingerprint"))) {
            if("sem_origem".equals(review.payload.get("decision"))&&linked.isEmpty()) state="sem_origem";
            if("confirmado".equals(review.payload.get("decision"))&&linked.size()==1&&linked.get(0).id.equals(review.payload.get("leadId"))
                &&leadFingerprint(linked.get(0)).equals(review.payload.get("leadFingerprint"))) state="confirmado";
        }
        var available=leads.stream().filter(l->value(l.payload,"saleId").isBlank()||sale.id.equals(l.payload.get("saleId"))).toList();
        var matches=available.stream().filter(l->!reasons(sale,l).isEmpty()&&!registeredLater(sale,l)).toList();
        var result=new LinkedHashMap<String,Object>();result.put("id",sale.id);result.put("alias",Objects.toString(sale.legacyId,Objects.toString(sale.publicId,sale.id)));
        result.put("buyer",value(sale.payload,"client"));result.put("date",value(sale.payload,"date"));
        result.put("vehicle",sale.getVehicle()==null?"Sem veículo":value(sale.getVehicle().getPayload(),"model")+" · "+value(sale.getVehicle().getPayload(),"plate"));
        result.put("state",state);result.put("candidateCount",matches.size());result.put("needsAttention",state.equals("pendente")&&(!matches.isEmpty()||review!=null||!linked.isEmpty()));
        result.put("reviewId",review==null?"":review.id);result.put("saleFingerprint",saleFingerprint(sale));result.put("review",review==null?Map.of():review.payload);
        if(details){result.put("candidates",matches.stream().map(l->option(sale,l)).toList());result.put("opportunities",available.stream().map(l->option(sale,l)).toList());
            result.put("buyerDocument",value(sale.payload,"clientDocument","client_document"));result.put("buyerPhone",value(sale.payload,"clientPhone","client_phone"));
            result.put("history",reviews.stream().filter(r->sale.id.equals(r.payload.get("saleId"))).sorted(Comparator.comparing((CrmRecord r)->value(r.payload,"at")).reversed()).map(r->r.payload).toList());}
        return result;
    }
    @Transactional(readOnly=true) public Object queue() {
        var sales=records.findByModuleOrderByIdAsc("vendas");var leads=records.findByModuleOrderByIdAsc("leads");var reviews=records.findByModuleOrderByIdAsc(REVIEWS);
        var saleIds=new HashSet<String>();sales.forEach(s->saleIds.add(s.id));
        var orphaned=leads.stream().filter(l->!value(l.payload,"saleId").isBlank()&&!saleIds.contains(value(l.payload,"saleId")))
            .map(l->Map.of("id",l.id,"name",value(l.payload,"name"))).toList();
        return Map.of("items",sales.stream().map(s->row(s,leads,reviews,false)).toList(),"orphaned",orphaned);
    }
    @Transactional(readOnly=true) public Object inspect(String ref) {
        return row(sale(ref,false),records.findByModuleOrderByIdAsc("leads"),records.findByModuleOrderByIdAsc(REVIEWS),true);
    }
    public Object decide(String ref,Map<String,Object> input,String who) {
        actor.bind();String decision=CaptureService.text(input,"decision",30,true);
        if(!Set.of("confirmado","sem_origem").contains(decision)) throw CrmService.bad("Decisão inválida.");
        String leadId=CaptureService.text(input,"leadId",36,false);CrmRecord lead=null;
        // Lock order matches the existing opportunity editor: lead before sale.
        if(decision.equals("confirmado")) lead=records.findOneById(leadId).filter(r->r.module.equals("leads")).orElseThrow(()->CrmService.bad("Selecione a oportunidade."));
        CrmRecord sale=sale(ref,true);
        if(!saleFingerprint(sale).equals(input.get("saleFingerprint"))) throw new ResponseStatusException(HttpStatus.CONFLICT,"Os dados da venda mudaram. Refaça a conferência.");
        var previous=latest(sale.id,records.findByModuleOrderByIdAsc(REVIEWS));
        if(!Objects.toString(input.get("reviewId"),"").equals(previous==null?"":previous.id))throw new ResponseStatusException(HttpStatus.CONFLICT,"Outra pessoa já conferiu esta venda. Atualize antes de salvar.");
        String reason=CaptureService.text(input,"reason",500,false);String origin="";BigDecimal commission=null;
        var event=new LinkedHashMap<String,Object>();event.put("saleId",sale.id);event.put("decision",decision);event.put("at",Instant.now().toString());event.put("actor",who);event.put("reason",reason);
        if(lead!=null){
            if(!Long.toString(lead.version).equals(Objects.toString(input.get("leadVersion"),""))) throw new ResponseStatusException(HttpStatus.CONFLICT,"A oportunidade mudou. Atualize a conferência.");
            String existing=value(lead.payload,"saleId");if(!existing.isBlank()&&!existing.equals(sale.id))throw CrmService.bad("Esta oportunidade já está vinculada a outra venda.");
            final String chosen=lead.id;
            if(records.findByModuleOrderByIdAsc("leads").stream().anyMatch(l->!l.id.equals(chosen)&&sale.id.equals(l.payload.get("saleId"))))throw CrmService.bad("A venda já está vinculada a outra oportunidade. Revise esse vínculo antes de substituí-lo.");
            if((reasons(sale,lead).isEmpty()||registeredLater(sale,lead))&&reason.isBlank())throw CrmService.bad("Explique por que esta venda deve ser atribuída à oportunidade.");
            if(differentVehicle(sale,lead)&&!Boolean.TRUE.equals(input.get("differentVehicleConfirmed")))throw CrmService.bad("Confirme que o comprador escolheu outro veículo.");
            String raw=CaptureService.text(input,"commissionExpected",30,false);
            if(!raw.isBlank())try{commission=new BigDecimal(raw);if(commission.signum()<0||commission.scale()>2||commission.compareTo(new BigDecimal("999999999.99"))>0)throw new IllegalArgumentException();}catch(Exception e){throw CrmService.bad("Informe uma comissão prevista válida, com até duas casas decimais.");}
            var payload=new LinkedHashMap<>(lead.payload);origin=value(payload,"acquisitionOrigin","origin");
            if(differentVehicle(sale,lead))payload.putIfAbsent("originalInterestVehicleId",lead.getVehicle().getId());
            lead.setVehicle(sale.getVehicle());payload.put("saleId",sale.id);payload.put("status","ganho");payload.put("updatedAt",Instant.now().toString());
            CaptureService.append(payload,who,"Origem da venda confirmada. Motivo: "+(reason.isBlank()?"Conferência do responsável":reason));lead.payload=payload;records.saveAndFlush(lead);
            event.put("leadId",lead.id);event.put("leadFingerprint",leadFingerprint(lead));event.put("origin",origin);event.put("commissionExpected",commission);event.put("commissionState",commission==null?"nao_definida":"prevista");
        }else{
            if(reason.isBlank())throw CrmService.bad("Informe o motivo para registrar que a venda não veio da captação.");
            if(records.findByModuleOrderByIdAsc("leads").stream().anyMatch(l->sale.id.equals(l.payload.get("saleId"))))throw CrmService.bad("Existe uma oportunidade vinculada. Revise o vínculo na oportunidade primeiro.");
        }
        event.put("saleFingerprint",saleFingerprint(sale));records.saveAndFlush(new CrmRecord(REVIEWS,event));
        return inspect(sale.id);
    }
}

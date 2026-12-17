package br.com.mcampos.crm;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only diagnostics. Never repairs imports or guesses missing business data. */
@Service
@Transactional(readOnly = true)
class RegistrationReview {
    record Issue(String code, String severity, String module, String recordId, String carId,
                 String label, String field, String message, List<String> relatedVehicleIds) {}
    record Report(List<Issue> issues, int checkedVehicles, int checkedSales, int checkedExpenses,
                  String generatedAt) {}
    private final DesktopService desktop;
    private final RecordRepository records;
    RegistrationReview(DesktopService desktop, RecordRepository records) { this.desktop = desktop; this.records = records; }
    Report read() {
        var snapshot=new LinkedHashMap<String,Object>();
        // Load vehicles first so typed links resolve in the same persistence context.
        for(String module:List.of("estoque","vendas","despesas","company_cnpjs")) {
            var projected=new ArrayList<Map<String,Object>>();
            for(var record:records.findByModuleOrderByIdAsc(module)) {
                var row=new LinkedHashMap<>(desktop.view(record));
                if(Set.of("vendas","despesas").contains(module)&&record.getVehicle()==null&&!carId(row).isBlank()) {
                    // Imported JSON is not proof of a real database relationship.
                    String unresolved="unresolved:"+carId(row);row.put("carId",unresolved);row.put("car_id",unresolved);
                }
                projected.add(row);
            }
            snapshot.put(module,projected);
        }
        return inspect(snapshot);
    }

    private static String text(Object value) { return Objects.toString(value, "").trim(); }
    private static Object field(Map<String,Object> row, String key, String legacy) { return VehicleFinance.field(row,key,legacy); }
    private static String carId(Map<String,Object> row) { return text(field(row,"carId","car_id")); }
    private static LocalDate date(Object value) {
        String raw=text(value);
        if (!raw.matches("\\d{4}-\\d{2}-\\d{2}")) return null;
        try { return LocalDate.parse(raw); } catch (DateTimeException e) { return null; }
    }
    private static String identifier(Object value) { return text(value).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]",""); }
    private static String label(Map<String,Object> car) {
        return text(car.get("model")) + " — " + (text(car.get("plate")).isBlank() ? "sem placa" : text(car.get("plate"))) + " · #" + text(car.get("id"));
    }
    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> rows(Map<String,Object> snapshot,String module) {
        return (List<Map<String,Object>>)snapshot.getOrDefault(module,List.of());
    }
    static Report inspect(Map<String,Object> snapshot) {
        var issues=new ArrayList<Issue>();
        var allCars=new LinkedHashMap<String,Map<String,Object>>();
        var cars=new LinkedHashMap<String,Map<String,Object>>();
        for(var car:rows(snapshot,"estoque")) {
            String id=text(car.get("id"));allCars.put(id,car);
            if(car.get("trashedAt")==null)cars.put(id,car);
        }
        var salesByCar=new HashMap<String,List<Map<String,Object>>>();
        int checkedSales=0,checkedExpenses=0;
        for(var sale:rows(snapshot,"vendas")) {
            String id=carId(sale);var car=allCars.get(id);
            if(car!=null&&car.get("trashedAt")!=null)continue;
            checkedSales++;
            String name=car==null?"Venda #"+text(sale.get("id")):label(car);
            if(car==null)add(issues,"sale.vehicle","error","vendas",sale,"",name,"vehicle","Venda sem veículo válido. O vínculo precisa ser revisado pela manutenção.");
            else salesByCar.computeIfAbsent(id,k->new ArrayList<>()).add(sale);
            if(text(sale.get("client")).isBlank())add(issues,"sale.buyer","error","vendas",sale,id,name,"buyer","Nome do comprador não informado.");
            if(text(field(sale,"clientDocument","client_document")).isBlank())add(issues,"sale.buyerDocument","warning","vendas",sale,id,name,"buyerDocument","CPF/CNPJ do comprador não informado.");
            String company=identifier(field(sale,"sellerCnpj","seller_cnpj"));
            if(company.isBlank())add(issues,"sale.company","warning","vendas",sale,id,name,"company","CNPJ da empresa vendedora não informado na venda.");
            else if(rows(snapshot,"company_cnpjs").stream().noneMatch(c->company.equals(identifier(c.get("cnpj")))))
                add(issues,"sale.companyUnknown","warning","vendas",sale,id,name,"company","CNPJ da venda sem empresa correspondente no cadastro. Solicite a conferência à manutenção.");
            else if(rows(snapshot,"company_cnpjs").stream().filter(c->company.equals(identifier(c.get("cnpj")))).map(c->text(c.get("name"))).filter(n->!n.isBlank()).distinct().count()!=1)
                add(issues,"sale.companyName","warning","vendas",sale,id,name,"company","Nome da empresa vendedora ausente ou ambíguo no cadastro. Solicite a conferência à manutenção.");
            BigDecimal value=VehicleFinance.amount(field(sale,"sellPrice","sell_price"));
            if(value==null||value.signum()<=0)add(issues,"sale.value","error","vendas",sale,id,name,"salePrice","Valor efetivo da venda ausente ou inválido.");
            LocalDate sold=date(sale.get("date"));
            if(sold==null)add(issues,"sale.date","error","vendas",sale,id,name,"saleDate","Data da venda ausente ou inválida.");
            if(car!=null&&sold!=null) {
                LocalDate bought=date(field(car,"purchaseDate","purchase_date"));
                if(bought!=null&&sold.isBefore(bought))add(issues,"sale.chronology","warning","vendas",sale,id,name,"saleDate","Data da venda anterior à data de entrada. Confira as duas datas.");
            }
        }
        for(var car:cars.values()) {
            String id=text(car.get("id")),name=label(car);var linked=salesByCar.getOrDefault(id,List.of());
            if(text(car.get("model")).isBlank())add(issues,"vehicle.model","error","estoque",car,id,name,"model","Modelo do veículo não informado.");
            var purchase=VehicleFinance.amount(field(car,"buyPrice","buy_price"));
            if(purchase==null)add(issues,"vehicle.purchase","warning","estoque",car,id,name,"purchasePrice","Valor de compra ausente ou inválido; o lucro não pode ser calculado com segurança.");
            // A genuine zero purchase is valid; no assumption that a consigned vehicle was acquired.
            if((purchase!=null&&purchase.signum()>0||!text(field(car,"purchaseDate","purchase_date")).isBlank())&&date(field(car,"purchaseDate","purchase_date"))==null)
                add(issues,"vehicle.purchaseDate","warning","estoque",car,id,name,"purchaseDate","Data de compra/entrada ausente ou inválida.");
            if(linked.isEmpty()&&"vendido".equals(car.get("status")))add(issues,"vehicle.saleMissing","error","estoque",car,id,name,"saleLink","Veículo vendido sem venda vinculada. Confira a documentação antes de registrar a venda.");
            if(linked.size()>1)add(issues,"vehicle.multipleSales","error","estoque",car,id,name,"saleLink","Mais de uma venda vinculada ao mesmo cadastro. Solicite revisão à manutenção; não exclua registros por suposição.");
            if(!linked.isEmpty()&&!"vendido".equals(car.get("status")))add(issues,"vehicle.saleStatus","error","estoque",car,id,name,"saleLink","Existe venda vinculada, mas a situação do veículo não é Vendido. Solicite revisão à manutenção.");
        }
        duplicates(issues,cars,"plate",7,"Placa");duplicates(issues,cars,"chassis",11,"Chassi");
        for(var expense:rows(snapshot,"despesas")) {
            String id=carId(expense);var car=allCars.get(id);
            if(car!=null&&car.get("trashedAt")!=null)continue;
            checkedExpenses++;
            String name="Despesa #"+text(expense.get("id"))+" — "+text(field(expense,"desc","description"));
            if(!id.isBlank()&&car==null)add(issues,"expense.vehicle","error","despesas",expense,"",name,"vehicle","Despesa aponta para veículo não encontrado. Confira o vínculo; despesas gerais podem ficar sem veículo.");
            if(date(expense.get("date"))==null)add(issues,"expense.date","error","despesas",expense,id,name,"expenseDate","Data da despesa ausente ou inválida.");
            if(VehicleFinance.amount(expense.get("val"))==null)add(issues,"expense.value","error","despesas",expense,id,name,"expenseValue","Valor da despesa ausente ou inválido.");
            if(text(field(expense,"desc","description")).isBlank())add(issues,"expense.description","warning","despesas",expense,id,name,"expenseDescription","Descrição da despesa não informada.");
        }
        issues.sort(Comparator.comparingInt((Issue i)->i.severity().equals("error")?0:1).thenComparing(Issue::label).thenComparing(Issue::code));
        return new Report(List.copyOf(issues),cars.size(),checkedSales,checkedExpenses,Instant.now().toString());
    }
    private static void add(List<Issue> issues,String code,String severity,String module,Map<String,Object> row,String carId,String label,String field,String message) {
        issues.add(new Issue(code,severity,module,text(row.get("id")),carId,label,field,message,List.of()));
    }
    private static void duplicates(List<Issue> issues,Map<String,Map<String,Object>> cars,String field,int minimum,String description) {
        var groups=new LinkedHashMap<String,List<Map<String,Object>>>();
        for(var car:cars.values()) {
            String value=identifier(car.get(field));
            if(value.length()<minimum||value.chars().distinct().count()<2||Set.of("SEMPLACA","NAOINFORMADO","NAOPOSSUI").contains(value))continue;
            groups.computeIfAbsent(value,k->new ArrayList<>()).add(car);
        }
        for(var group:groups.values())if(group.size()>1)for(var car:group) {
            String id=text(car.get("id"));
            var related=group.stream().map(c->text(c.get("id"))).filter(other->!other.equals(id)).toList();
            issues.add(new Issue("vehicle.duplicate."+field,"warning","estoque",id,id,label(car),field,
                description+" também consta em outro cadastro. Pode ser recompra; confirme antes de alterar ou excluir.",related));
        }
    }
}

package br.com.mcampos.crm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RegistrationReviewTest {
    Map<String,Object> car(String id) { return new LinkedHashMap<>(Map.of("id",id,"model","Veículo","status","disponivel","buyPrice",100,"purchaseDate","2026-11-01")); }
    Map<String,Object> sale(String id,String vehicle) { return new LinkedHashMap<>(Map.of("id",id,"carId",vehicle,"client","Comprador","clientDocument","00123456789","sellerCnpj","00.000.000/0001-00","sellPrice",200,"date","2026-11-02")); }
    Map<String,Object> snapshot(List<Map<String,Object>> cars,List<Map<String,Object>> sales,List<Map<String,Object>> expenses) {
        return Map.of("estoque",cars,"vendas",sales,"despesas",expenses,"company_cnpjs",List.of(Map.of("cnpj","00000000000100","name","Empresa")));
    }
    Set<String> codes(RegistrationReview.Report report) { return new HashSet<>(report.issues().stream().map(RegistrationReview.Issue::code).toList()); }
    @Test void completeRecordsAndGeneralExpensesProduceNoIssuesAndAreNotMutated() {
        var car=car("1");car.put("status","vendido");var sale=sale("2","1");
        var data=snapshot(List.of(Collections.unmodifiableMap(car)),List.of(Collections.unmodifiableMap(sale)),List.of(Map.of("id","3","desc","Aluguel","date","2026-11-03","val",0)));
        String before=data.toString();var report=RegistrationReview.inspect(data);
        assertTrue(report.issues().isEmpty());assertEquals(1,report.checkedVehicles());assertEquals(1,report.checkedSales());assertEquals(1,report.checkedExpenses());assertEquals(before,data.toString());
    }
    @Test void zeroPurchaseIsValidAndMissingMoneyIsNotInvented() {
        var zero=car("1");zero.put("buyPrice",0);zero.remove("purchaseDate");
        assertTrue(RegistrationReview.inspect(snapshot(List.of(zero),List.of(),List.of())).issues().isEmpty());
        zero.remove("buyPrice");assertEquals(Set.of("vehicle.purchase"),codes(RegistrationReview.inspect(snapshot(List.of(zero),List.of(),List.of()))));
        var paid=car("2");paid.put("purchaseDate","2026-02-30");assertEquals(Set.of("vehicle.purchaseDate"),codes(RegistrationReview.inspect(snapshot(List.of(paid),List.of(),List.of()))));
    }
    @Test void incompleteSalesExposeSeparateFieldsAndInvalidDatesAndAmounts() {
        var car=car("1");car.put("status","vendido");var sale=sale("2","1");sale.put("client","");sale.remove("clientDocument");sale.remove("sellerCnpj");sale.put("date","2026-02-30");sale.put("sellPrice",-1);
        assertEquals(Set.of("sale.buyer","sale.buyerDocument","sale.company","sale.date","sale.value"),codes(RegistrationReview.inspect(snapshot(List.of(car),List.of(sale),List.of()))));
        sale.put("date","2026-10-01");sale.put("sellPrice",200);sale.put("sellerCnpj","XX000000000100");
        assertTrue(codes(RegistrationReview.inspect(snapshot(List.of(car),List.of(sale),List.of()))).containsAll(Set.of("sale.chronology","sale.companyUnknown")));
    }
    @Test void linksAreCheckedButTrashAndGeneralExpensesAreNotFalseOrphans() {
        var trashed=car("trash");trashed.put("trashedAt","2026-11-01T00:00:00Z");var sold=car("sold");sold.put("status","vendido");
        var report=RegistrationReview.inspect(snapshot(List.of(trashed,sold),List.of(sale("s","missing"),sale("t","trash")),List.of(Map.of("id","e","carId","missing","date","invalid","val","invalid"),Map.of("id","general","desc","Geral","date","2026-11-01","val",10),Map.of("id","trashExpense","carId","trash"))));
        assertEquals(1,report.checkedVehicles());assertEquals(1,report.checkedSales());assertEquals(2,report.checkedExpenses());
        assertTrue(codes(report).containsAll(Set.of("sale.vehicle","vehicle.saleMissing","expense.vehicle","expense.date","expense.value")));
        assertTrue(report.issues().stream().noneMatch(i->Set.of("general","t","trashExpense").contains(i.recordId())));
    }
    @Test void duplicateIdentifiersAreWarningsWithRelatedRecordsAndIgnoreTrashAndEmptyPlaceholders() {
        var first=car("1");first.put("plate","abc-1d23");first.put("chassis","9BW 12345678901234");
        var second=car("2");second.put("plate","ABC1D23");second.put("chassis","9BW12345678901234");
        var trash=car("3");trash.put("plate","ABC1D23");trash.put("trashedAt","2026-11-01T00:00:00Z");
        var report=RegistrationReview.inspect(snapshot(List.of(first,second,trash),List.of(),List.of()));
        assertEquals(4,report.issues().size());assertTrue(report.issues().stream().allMatch(i->i.severity().equals("warning")&&i.relatedVehicleIds().size()==1&&!i.relatedVehicleIds().contains("3")));
        first.put("plate","SEM PLACA");second.put("plate","SEM PLACA");first.put("chassis","00000000000000000");second.put("chassis","00000000000000000");
        assertTrue(RegistrationReview.inspect(snapshot(List.of(first,second),List.of(),List.of())).issues().isEmpty());
    }
    @Test void multipleSalesAndStatusMismatchAreExplicitInsteadOfChoosingTheFirstSale() {
        var report=RegistrationReview.inspect(snapshot(List.of(car("1")),List.of(sale("s1","1"),sale("s2","1")),List.of()));
        assertEquals(Set.of("vehicle.multipleSales","vehicle.saleStatus"),codes(report));
        assertTrue(report.issues().stream().allMatch(i->i.severity().equals("error")));
    }
}

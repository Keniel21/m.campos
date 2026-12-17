package br.com.mcampos.crm;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class FinancialSnapshot {
    record Data(Map<String,Map<String,Object>> cars, Map<String,Map<String,Object>> sales) {}
    Data read(List<CrmRecord> cars, List<CrmRecord> sales, List<CrmRecord> expenses) {
        var salesByCar = new HashMap<String,List<Map<String,Object>>>();
        var expensesByCar = new HashMap<String,List<Map<String,Object>>>();
        for (var item : sales) if (item.getVehicle() != null) salesByCar.computeIfAbsent(item.getVehicle().getId(), k -> new ArrayList<>()).add(item.getPayload());
        for (var item : expenses) if (item.getVehicle() != null) expensesByCar.computeIfAbsent(item.getVehicle().getId(), k -> new ArrayList<>()).add(item.getPayload());
        var byUuid = new HashMap<String,Map<String,Object>>();
        var byAlias = new LinkedHashMap<String,Map<String,Object>>();
        for (var car : cars) {
            var finance = VehicleFinance.calculate(car.getPayload(),salesByCar.getOrDefault(car.getId(),List.of()),expensesByCar.getOrDefault(car.getId(),List.of()));
            byUuid.put(car.getId(),finance); byAlias.put(Long.toString(DesktopService.alias(car)),finance);
        }
        var saleValues = new LinkedHashMap<String,Map<String,Object>>();
        for (var sale : sales) {
            Map<String,Object> finance = sale.getVehicle() == null ? null : byUuid.get(sale.getVehicle().getId());
            if (finance == null) {
                finance = new LinkedHashMap<>(); finance.put("state","incomplete"); finance.put("result",null); finance.put("margin",null); finance.put("note","Veículo vinculado não encontrado.");
            }
            saleValues.put(Long.toString(DesktopService.alias(sale)),finance);
        }
        return new Data(byAlias,saleValues);
    }
}

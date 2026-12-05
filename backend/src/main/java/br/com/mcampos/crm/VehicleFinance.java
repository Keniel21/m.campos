package br.com.mcampos.crm;

import java.math.*;
import java.util.*;

/** One monetary rule for persisted sales, read projections and exports. */
final class VehicleFinance {
    private VehicleFinance() {}
    static BigDecimal amount(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        try { var n = new BigDecimal(value.toString()); return n.signum() < 0 ? null : n.setScale(2, RoundingMode.HALF_UP); }
        catch (NumberFormatException e) { return null; }
    }
    static Object field(Map<String,Object> data, String key, String legacy) { return data.get(key) != null ? data.get(key) : data.get(legacy); }
    static BigDecimal result(BigDecimal sale, BigDecimal purchase, BigDecimal expenses) {
        return sale == null || purchase == null || expenses == null ? null : sale.subtract(purchase).subtract(expenses).setScale(2, RoundingMode.HALF_UP);
    }
    static BigDecimal margin(BigDecimal result, BigDecimal sale) {
        return result == null || sale == null || sale.signum() <= 0 ? null : result.multiply(BigDecimal.valueOf(100)).divide(sale, 4, RoundingMode.HALF_UP);
    }
    static Map<String,Object> calculate(Map<String,Object> car, List<Map<String,Object>> sales, List<Map<String,Object>> expenses) {
        var output = new LinkedHashMap<String,Object>();
        var purchase = amount(field(car,"buyPrice","buy_price"));
        BigDecimal costs = BigDecimal.ZERO.setScale(2);
        for (var expense : expenses) {
            var value = amount(expense.get("val"));
            if (value == null) { costs = null; break; }
            costs = costs.add(value);
        }
        var advertised = amount(field(car,"sellPrice","sell_price"));
        String status = Objects.toString(car.get("status"),"");
        var sale = sales.size() == 1 ? amount(field(sales.getFirst(),"sellPrice","sell_price")) : null;
        boolean realized = status.equals("vendido") && sales.size() == 1 && sale != null && sale.signum() > 0 && purchase != null && costs != null;
        String note = sales.size() > 1 ? "Mais de uma venda vinculada; revisar o histórico." : purchase == null ? "Valor de compra não informado ou inválido." : costs == null ? "Despesa vinculada sem valor válido." : status.equals("vendido") && !realized ? "Venda vinculada ausente ou sem valor válido." : !status.equals("vendido") && !sales.isEmpty() ? "Venda vinculada incompatível com a situação do veículo." : "";
        var actualResult = realized ? result(sale,purchase,costs) : null;
        boolean estimate = !status.equals("vendido") && sales.isEmpty();
        output.put("purchase",purchase); output.put("expenses",costs);
        output.put("totalCost",purchase == null || costs == null ? null : purchase.add(costs));
        output.put("advertisedPrice",advertised); output.put("salePrice",realized ? sale : null);
        output.put("result",actualResult); output.put("margin",margin(actualResult,sale));
        var estimated = estimate ? result(advertised,purchase,costs) : null;
        output.put("estimatedResult",estimated); output.put("estimatedMargin",estimate ? margin(estimated,advertised) : null);
        output.put("state",realized ? "realized" : note.isEmpty() ? "estimated" : "incomplete");
        output.put("note",note);
        output.put("saleDate",sales.size() == 1 ? sales.getFirst().get("date") : null);
        return output;
    }
}

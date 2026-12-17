package br.com.mcampos.crm;

import java.util.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VehicleFinanceTest {
    @Test void usesAllLinkedCostsAndActualSaleInsteadOfAdvertisedOrStoredProfit() {
        var r = VehicleFinance.calculate(Map.of("buyPrice",100000,"sellPrice",150000,"status","vendido"), List.of(Map.of("sellPrice",120000,"profit",999999)), List.of(Map.of("val",1000),Map.of("val",2000)));
        assertEquals(new BigDecimal("17000.00"),r.get("result")); assertEquals(new BigDecimal("14.1667"),r.get("margin")); assertNull(r.get("estimatedResult"));
    }
    @Test void unsoldVehiclesHaveEstimatesOnlyAndAllowGenuineZeroPurchase() {
        var r=VehicleFinance.calculate(Map.of("buyPrice",0,"sellPrice",100,"status","disponivel"),List.of(),List.of(Map.of("val",25)));
        assertNull(r.get("result")); assertEquals(new BigDecimal("75.00"),r.get("estimatedResult"));
    }
    @Test void missingPurchaseAmbiguousSalesAndInvalidExpensesNeverBecomeZeroProfit() {
        var sale=Map.<String,Object>of("sellPrice",100);
        for(var r:List.of(VehicleFinance.calculate(Map.of("status","vendido"),List.of(sale),List.of()),VehicleFinance.calculate(Map.of("status","vendido","buyPrice",50),List.of(sale,sale),List.of()),VehicleFinance.calculate(Map.of("status","vendido","buyPrice",50),List.of(sale),List.of(Map.of("val","invalid"))))) {assertNull(r.get("result"));assertEquals("incomplete",r.get("state"));assertFalse(r.get("note").toString().isBlank());}
    }
    @Test void centsLossAndZeroRevenueAreHandledExplicitly() {
        var r=VehicleFinance.calculate(Map.of("status","vendido","buyPrice","0.30"),List.of(Map.of("sellPrice","0.60")),List.of(Map.of("val","0.10"),Map.of("val","0.20")));
        assertEquals(new BigDecimal("0.00"),r.get("result"));
        assertEquals(new BigDecimal("-100.00"),VehicleFinance.result(new BigDecimal("100"),new BigDecimal("150"),new BigDecimal("50")));
        assertNull(VehicleFinance.margin(BigDecimal.ZERO,BigDecimal.ZERO));
    }
}

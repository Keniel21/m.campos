package br.com.mcampos.crm;

import java.util.*;
import java.math.BigDecimal;
import java.io.ByteArrayInputStream;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.usermodel.CellType;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:workbook;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}","spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.jwt-secret=desktop-test-secret-with-at-least-32-bytes","app.admin-email=admin@example.com","app.admin-password=long-test-password","app.import-directory=","app.frontend-directory=.."})
@ActiveProfiles("desktop") @AutoConfigureMockMvc
class VehicleWorkbookTest {
    @Autowired DesktopService desktop;
    @Autowired VehicleWorkbook reports;
    @Autowired RecordRepository records;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @BeforeEach void clean() { for(String module:CrmService.MODULES)if(!module.equals("estoque"))records.deleteAll(records.findByModuleOrderByIdAsc(module));records.flush();records.deleteAll(records.findByModuleOrderByIdAsc("estoque"));records.flush(); }
    long car(String model,Object buy,Object sell) {var data=new LinkedHashMap<String,Object>();data.put("model",model);data.put("status","disponivel");if(buy!=null)data.put("buyPrice",buy);data.put("sellPrice",sell);data.put("year","2024/2025");data.put("chassis","00001234567890123");data.put("plate","ABC1D23");return ((Number)desktop.save("estoque",null,data).get("id")).longValue();}
    void sale(long id,Object value) {desktop.save("vendas",null,Map.of("client","Teste","carId",id,"sellPrice",value,"date","2026-11-01"));}
    void expense(long id,Object value) {desktop.save("despesas",null,Map.of("desc","Revisão","carId",id,"val",value,"date","2026-12-01"));}
    @Test void registrationReviewReadsWithoutWritesAndReflectsCorrectionsAndTrash() throws Exception {
        long id=car("Conferir",100,200);
        String before=mapper.writeValueAsString(desktop.snapshot());
        mvc.perform(get("/api/desktop/crm/review")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.checkedVehicles").value(1)).andExpect(jsonPath("$.issues[0].code").value("vehicle.purchaseDate"));
        assertEquals(before,mapper.writeValueAsString(desktop.snapshot()));
        desktop.save("estoque",id,Map.of("purchaseDate","2026-11-01"));
        mvc.perform(get("/api/desktop/crm/review")).andExpect(status().isOk()).andExpect(jsonPath("$.issues").isEmpty());
        desktop.delete("estoque",id);
        mvc.perform(get("/api/desktop/crm/review")).andExpect(status().isOk()).andExpect(jsonPath("$.checkedVehicles").value(0)).andExpect(jsonPath("$.issues").isEmpty());
    }
    @Test void registrationReviewDoesNotMistakeImportedJsonForAnActualDatabaseLink() throws Exception {
        long id=car("Vínculo real",100,200);
        var orphan=new CrmRecord("despesas",Map.of("desc","Importada","date","2026-11-01","val",10,"carId",id));
        orphan=records.saveAndFlush(orphan);
        mvc.perform(get("/api/desktop/crm/review")).andExpect(status().isOk())
            .andExpect(jsonPath("$.issues[?(@.code == 'expense.vehicle')]").isNotEmpty());
        assertNull(records.findById(orphan.getId()).orElseThrow().getVehicle());
        // Only the operator's explicit correction removes the obsolete JSON reference.
        desktop.save("despesas",DesktopService.alias(orphan),Collections.singletonMap("car_id",null));
        mvc.perform(get("/api/desktop/crm/review")).andExpect(status().isOk())
            .andExpect(jsonPath("$.issues[?(@.code == 'expense.vehicle')]").isEmpty());
        var corrected=records.findById(orphan.getId()).orElseThrow();assertNull(corrected.getPayload().get("carId"));assertNull(corrected.getPayload().get("car_id"));
    }
    @Test @SuppressWarnings("unchecked") void xlsxUsesTextIdentifiersTypedMoneyAndSameBackendResultsWithoutWritingOnRead() throws Exception {
        long id=car("=1+1; \"Offroad\"",100000,150000);sale(id,120000);expense(id,3000);
        var raw=records.findByModuleOrderByIdAsc("vendas").getFirst();var payload=new LinkedHashMap<>(raw.getPayload());payload.put("profit",999999);raw.setPayload(payload);records.saveAndFlush(raw);
        var before=records.findByModuleOrderByIdAsc("vendas").getFirst().getPayload();
        var request=new VehicleWorkbook.Request("sales",List.of(Long.toString(id)),Map.of("mode","sale","start","2026-11-01","end","2026-11-01"),"","vendido");
        mvc.perform(post("/api/desktop/crm/reports/vehicles.xlsx").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(request))).andExpect(status().isForbidden());
        byte[] bytes=mvc.perform(post("/api/desktop/crm/reports/vehicles.xlsx").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(request))).andExpect(status().isOk()).andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).andReturn().getResponse().getContentAsByteArray();
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var row=book.getSheet("Vendas").getRow(1);assertEquals(CellType.STRING,row.getCell(0).getCellType());assertEquals(Long.toString(id),row.getCell(0).getStringCellValue());assertEquals("=1+1; \"Offroad\"",row.getCell(1).getStringCellValue());assertEquals("00001234567890123",row.getCell(19).getStringCellValue());
            assertEquals(CellType.NUMERIC,row.getCell(12).getCellType());assertEquals(17000,row.getCell(12).getNumericCellValue());assertEquals(3000,row.getCell(8).getNumericCellValue());assertEquals(120000,row.getCell(11).getNumericCellValue());assertEquals(17000,book.getSheet("Resumo").getRow(9).getCell(1).getNumericCellValue());assertNull(book.getSheet("Vendas").getPaneInformation());assertTrue(book.getSheet("Vendas").getCTWorksheet().isSetAutoFilter());assertEquals(CellType.BLANK,row.getCell(14).getCellType());
        }
        var snapshot=desktop.snapshot();var car=((List<Map<String,Object>>)snapshot.get("estoque")).getFirst();var finance=(Map<String,Object>)car.get("financials");assertEquals(new BigDecimal("17000.00"),finance.get("result"));assertEquals(before,records.findByModuleOrderByIdAsc("vendas").getFirst().getPayload());
        expense(id,2000);try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))){assertEquals(15000,book.getSheetAt(0).getRow(1).getCell(12).getNumericCellValue());}
    }
    @Test void previewAndSelectedWorkbookShareValuesOrderAndStaleDataProtection() throws Exception {
        long id=car("<script>Veículo</script>",100000,150000);sale(id,120000);expense(id,3000);
        var period=Map.of("mode","sale","start","2026-11-01","end","2026-11-30");
        var request=new VehicleWorkbook.Request("sales",null,period,"","vendido");
        String before=mapper.writeValueAsString(desktop.snapshot());
        mvc.perform(post("/api/desktop/crm/reports/vehicles/preview").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(request))).andExpect(status().isForbidden());
        mvc.perform(post("/api/desktop/crm/reports/vehicles/preview").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(request))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.rows[0][12]").value(17000));
        var preview=reports.preview(request);assertEquals(List.of(""+id),preview.vehicleIds());
        var custom=new VehicleWorkbook.Request("sales",preview.vehicleIds(),period,"","vendido",List.of("profit","model","chassis"),preview.hash());
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(custom)))) {
            assertEquals(1,book.getNumberOfSheets());var sheet=book.getSheetAt(0);
            assertEquals(3,sheet.getRow(0).getLastCellNum());assertEquals("Lucro após despesas (R$)",sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals(17000,sheet.getRow(1).getCell(0).getNumericCellValue());assertEquals("<script>Veículo</script>",sheet.getRow(1).getCell(1).getStringCellValue());assertEquals("00001234567890123",sheet.getRow(1).getCell(2).getStringCellValue());
            assertNull(sheet.getPaneInformation());assertFalse(sheet.getRow(0).getCell(0).getCellStyle().getFont().getBold());
        }
        assertEquals(before,mapper.writeValueAsString(desktop.snapshot()));
        expense(id,2000);var stale=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(custom));assertEquals(409,stale.getStatusCode().value());
        for(var columns:List.of(List.<String>of(),List.of("profit","profit"),List.of("password")))assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(new VehicleWorkbook.Request("sales",preview.vehicleIds(),period,"","vendido",columns,null)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.preview(new VehicleWorkbook.Request("sales",null,Map.of("mode","sale","start","2026-11-31","end","2026-12-01"),"","vendido")));
        var empty=reports.preview(new VehicleWorkbook.Request("sales",null,Map.of("mode","sale","start","2027-01-01","end","2027-01-31"),"","vendido"));assertEquals(0,empty.total());assertTrue(empty.rows().isEmpty());
    }
    @Test void previewLimitsVisibleRowsButExportsTheEntireSelection() throws Exception {
        var service=org.mockito.Mockito.mock(DesktopService.class);
        var cars=new ArrayList<Map<String,Object>>();
        for(int i=0;i<105;i++)cars.add(Map.of("id",""+i,"model","Modelo "+i,"status","vendido","financials",Map.of("saleDate","2026-11-01","state","incomplete")));
        var snapshot=new HashMap<String,Object>();snapshot.put("estoque",cars);
        for(String module:List.of("pendencias","status_mc_options","status_options","purchase_store_options","vendas","company_cnpjs"))snapshot.put(module,List.of());
        org.mockito.Mockito.when(service.snapshot()).thenReturn(snapshot);
        var builder=new VehicleWorkbook(service);var period=Map.of("mode","sale","start","2026-11-01","end","2026-11-30");
        var preview=builder.preview(new VehicleWorkbook.Request("sales",null,period,"","vendido"));
        assertEquals(100,preview.rows().size());assertEquals(105,preview.total());assertEquals(105,preview.vehicleIds().size());
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(builder.export(new VehicleWorkbook.Request("sales",preview.vehicleIds(),period,"","vendido",List.of("id","model"),preview.hash()))))) {
            assertEquals(106,book.getSheetAt(0).getPhysicalNumberOfRows());
        }
    }
    @Test void inventoryKeepsEstimatesAndMissingResultsSeparateAndWeightsMarginsByRevenue() throws Exception {
        long first=car("Primeiro",100,200);sale(first,200);expense(first,20);
        long second=car("Segundo",800,1000);sale(second,1000);
        long unsold=car("Disponível",50,100);long missing=car("Compra desconhecida",null,100);sale(missing,100);
        var request=new VehicleWorkbook.Request("inventory",List.of(""+first,""+second,""+unsold,""+missing),Map.of("mode","none"),"","todos");
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))) {
            assertEquals(280,book.getSheet("Resumo").getRow(9).getCell(1).getNumericCellValue());assertEquals(0.233333,book.getSheet("Resumo").getRow(10).getCell(1).getNumericCellValue(),0.000001);assertEquals(CellType.BLANK,book.getSheetAt(0).getRow(3).getCell(12).getCellType());assertEquals(50,book.getSheetAt(0).getRow(3).getCell(14).getNumericCellValue());assertEquals(CellType.BLANK,book.getSheetAt(0).getRow(4).getCell(12).getCellType());assertFalse(book.getSheetAt(0).getRow(4).getCell(26).getStringCellValue().isBlank());
        }
        desktop.delete("estoque",first);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(request));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(new VehicleWorkbook.Request("sales",List.of(""+second),Map.of("mode","none"),"","vendido")));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(new VehicleWorkbook.Request("sales",List.of(""+second),Map.of("mode","sale","start","2026-11-31","end","2026-12-01"),"","vendido")));
    }
    @Test void buyerAndCompanyComeFromLinkedSaleWithoutGuessingOrFreezingColumns() throws Exception {
        long id=car("Exportação",100,200);
        desktop.save("company_cnpjs",null,Map.of("name","Empresa correta","cnpj","00.000.000/0001-00"));
        desktop.save("company_cnpjs",null,Map.of("name","Padrão incorreto","cnpj","11.111.111/0001-11","isDefault",true));
        desktop.save("vendas",null,Map.of("client","Comprador da venda","client_document","00123456789","seller_cnpj","00000000000100","carId",id,"sellPrice",200,"date","2026-11-01"));
        var request=new VehicleWorkbook.Request("inventory",List.of(""+id),Map.of("mode","none"),"","todos");
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))) {
            var sheet=book.getSheetAt(0);var row=sheet.getRow(1);
            assertEquals("ID do veículo",sheet.getRow(0).getCell(0).getStringCellValue());
            assertEquals("Lucro após despesas (R$)",sheet.getRow(0).getCell(12).getStringCellValue());
            assertEquals("Comprador da venda",row.getCell(27).getStringCellValue());
            assertEquals("00123456789",row.getCell(28).getStringCellValue());
            assertEquals("Empresa correta",row.getCell(29).getStringCellValue());
            assertEquals("00000000000100",row.getCell(30).getStringCellValue());
            assertEquals(CellType.STRING,row.getCell(30).getCellType());
            assertNull(sheet.getPaneInformation());assertEquals("A1:AE2",sheet.getCTWorksheet().getAutoFilter().getRef());
            assertEquals(0,sheet.getNumMergedRegions());assertFalse(sheet.getRow(0).getCell(0).getCellStyle().getFont().getBold());
        }
        var sale=records.findByModuleOrderByIdAsc("vendas").getFirst();var payload=new LinkedHashMap<>(sale.getPayload());payload.remove("sellerCnpj");payload.remove("seller_cnpj");payload.remove("clientDocument");payload.remove("client_document");sale.setPayload(payload);sale=records.saveAndFlush(sale);
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))) {
            var row=book.getSheetAt(0).getRow(1);for(int column:List.of(28,29,30))assertEquals("",row.getCell(column).getStringCellValue());
        }
        payload.put("sellerCnpj","99.999.999/0001-99");sale.setPayload(payload);sale=records.saveAndFlush(sale);
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))) {
            var row=book.getSheetAt(0).getRow(1);assertEquals("",row.getCell(29).getStringCellValue());assertEquals("99.999.999/0001-99",row.getCell(30).getStringCellValue());
        }
        var duplicate=new CrmRecord("vendas",new LinkedHashMap<>(sale.getPayload()));duplicate.setVehicle(sale.getVehicle());records.saveAndFlush(duplicate);
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))) {
            var row=book.getSheetAt(0).getRow(1);for(int column:List.of(27,28,29,30))assertEquals("",row.getCell(column).getStringCellValue());assertEquals(CellType.BLANK,row.getCell(12).getCellType());
        }
    }

}

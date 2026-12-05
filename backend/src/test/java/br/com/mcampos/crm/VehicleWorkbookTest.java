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
    @Test @SuppressWarnings("unchecked") void xlsxUsesTextIdentifiersTypedMoneyAndSameBackendResultsWithoutWritingOnRead() throws Exception {
        long id=car("=1+1; \"Offroad\"",100000,150000);sale(id,120000);expense(id,3000);
        var raw=records.findByModuleOrderByIdAsc("vendas").getFirst();var payload=new LinkedHashMap<>(raw.getPayload());payload.put("profit",999999);raw.setPayload(payload);records.saveAndFlush(raw);
        var before=records.findByModuleOrderByIdAsc("vendas").getFirst().getPayload();
        var request=new VehicleWorkbook.Request("sales",List.of(Long.toString(id)),Map.of("mode","sale","start","2026-11-01","end","2026-11-01"),"","vendido");
        mvc.perform(post("/api/desktop/crm/reports/vehicles.xlsx").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(request))).andExpect(status().isForbidden());
        byte[] bytes=mvc.perform(post("/api/desktop/crm/reports/vehicles.xlsx").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(request))).andExpect(status().isOk()).andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).andReturn().getResponse().getContentAsByteArray();
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var row=book.getSheet("Vendas").getRow(7);assertEquals(CellType.STRING,row.getCell(0).getCellType());assertEquals(Long.toString(id),row.getCell(0).getStringCellValue());assertEquals("=1+1; \"Offroad\"",row.getCell(1).getStringCellValue());assertEquals("00001234567890123",row.getCell(19).getStringCellValue());
            assertEquals(CellType.NUMERIC,row.getCell(12).getCellType());assertEquals(17000,row.getCell(12).getNumericCellValue());assertEquals(3000,row.getCell(8).getNumericCellValue());assertEquals(120000,row.getCell(11).getNumericCellValue());assertEquals(17000,book.getSheet("Resumo").getRow(9).getCell(1).getNumericCellValue());assertTrue(book.getSheet("Vendas").getPaneInformation().isFreezePane());assertTrue(book.getSheet("Vendas").getCTWorksheet().isSetAutoFilter());assertEquals(CellType.BLANK,row.getCell(14).getCellType());
        }
        var snapshot=desktop.snapshot();var car=((List<Map<String,Object>>)snapshot.get("estoque")).getFirst();var finance=(Map<String,Object>)car.get("financials");assertEquals(new BigDecimal("17000.00"),finance.get("result"));assertEquals(before,records.findByModuleOrderByIdAsc("vendas").getFirst().getPayload());
        expense(id,2000);try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))){assertEquals(15000,book.getSheetAt(0).getRow(7).getCell(12).getNumericCellValue());}
    }
    @Test void inventoryKeepsEstimatesAndMissingResultsSeparateAndWeightsMarginsByRevenue() throws Exception {
        long first=car("Primeiro",100,200);sale(first,200);expense(first,20);
        long second=car("Segundo",800,1000);sale(second,1000);
        long unsold=car("Disponível",50,100);long missing=car("Compra desconhecida",null,100);sale(missing,100);
        var request=new VehicleWorkbook.Request("inventory",List.of(""+first,""+second,""+unsold,""+missing),Map.of("mode","none"),"","todos");
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(reports.export(request)))) {
            assertEquals(280,book.getSheet("Resumo").getRow(9).getCell(1).getNumericCellValue());assertEquals(0.233333,book.getSheet("Resumo").getRow(10).getCell(1).getNumericCellValue(),0.000001);assertEquals(CellType.BLANK,book.getSheetAt(0).getRow(9).getCell(12).getCellType());assertEquals(50,book.getSheetAt(0).getRow(9).getCell(14).getNumericCellValue());assertEquals(CellType.BLANK,book.getSheetAt(0).getRow(10).getCell(12).getCellType());assertFalse(book.getSheetAt(0).getRow(10).getCell(26).getStringCellValue().isBlank());
        }
        desktop.delete("estoque",first);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(request));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(new VehicleWorkbook.Request("sales",List.of(""+second),Map.of("mode","none"),"","vendido")));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.export(new VehicleWorkbook.Request("sales",List.of(""+second),Map.of("mode","sale","start","2026-11-31","end","2026-12-01"),"","vendido")));
    }
}

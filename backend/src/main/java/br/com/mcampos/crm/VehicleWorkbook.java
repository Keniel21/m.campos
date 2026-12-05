package br.com.mcampos.crm;

import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class VehicleWorkbook {
    record Request(String kind, List<String> vehicleIds, Map<String,String> period, String query, String status) {}
    private final DesktopService desktop;
    VehicleWorkbook(DesktopService desktop) { this.desktop = desktop; }
    private static String text(Object value) { return Objects.toString(value,""); }
    private static LocalDate date(Object value) { try { return LocalDate.parse(text(value)); } catch (Exception e) { return null; } }
    @SuppressWarnings("unchecked")
    byte[] export(Request request) throws IOException {
        if (request == null || !Set.of("inventory","sales").contains(text(request.kind()))) throw CrmService.bad("Selecione Estoque ou Vendas do período.");
        if (request.vehicleIds() == null || request.vehicleIds().size() > 10000) throw CrmService.bad("Seleção de veículos inválida.");
        var period = request.period() == null ? Map.<String,String>of() : request.period();
        String mode = period.getOrDefault("mode","none");
        if (!Set.of("none","sale","entry").contains(mode)) throw CrmService.bad("Tipo de período inválido.");
        LocalDate start = date(period.get("start")), end = date(period.get("end"));
        if (!mode.equals("none") && (start == null || end == null || start.isAfter(end))) throw CrmService.bad("Informe um período válido, com início anterior ou igual ao fim.");
        if (request.kind().equals("sales") && !mode.equals("sale")) throw CrmService.bad("Selecione Data da venda e o período desejado antes de exportar vendas.");
        var snapshot = desktop.snapshot();
        var cars = (List<Map<String,Object>>)snapshot.get("estoque");
        var lookup = new HashMap<String,Map<String,Object>>();
        for (var car : cars) lookup.put(text(car.get("id")),car);
        var selection = new ArrayList<Map<String,Object>>();
        String query = text(request.query()).trim().toLowerCase(Locale.ROOT);
        for (String id : new LinkedHashSet<>(request.vehicleIds())) {
            var car = lookup.get(id);
            if (car == null || car.get("trashedAt") != null) throw CrmService.bad("A seleção mudou. Atualize o estoque antes de exportar.");
            var finance = (Map<String,Object>)car.get("financials");
            if (!query.isBlank() && List.of("model","year","plate","color","chassis").stream().noneMatch(k -> text(car.get(k)).toLowerCase(Locale.ROOT).contains(query))) throw CrmService.bad("A seleção não corresponde à busca atual.");
            String status = mode.equals("sale") ? "vendido" : text(request.status());
            if (!status.isBlank() && !status.equals("todos") && !status.equals(car.get("status"))) throw CrmService.bad("A situação dos veículos mudou. Atualize o estoque.");
            if (!mode.equals("none")) {
                var reference = date(mode.equals("sale") ? finance.get("saleDate") : VehicleFinance.field(car,"purchaseDate","purchase_date"));
                if (reference == null || reference.isBefore(start) || reference.isAfter(end)) throw CrmService.bad("A seleção não corresponde ao período. Atualize o estoque.");
            }
            selection.add(car);
        }
        try (var workbook = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            workbook.getFontAt(0).setFontName("Arial"); workbook.getFontAt(0).setFontHeightInPoints((short)10);
            var stylesheet = workbook.getStylesSource().getCTStylesheet();
            var stylesRoot = stylesheet.getDomNode();
            var document = stylesRoot.getOwnerDocument();
            String namespace = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
            var normalStyles = document.createElementNS(namespace,"cellStyles"); normalStyles.setAttribute("count","1");
            var normal = document.createElementNS(namespace,"cellStyle"); normal.setAttribute("name","Normal"); normal.setAttribute("xfId","0"); normal.setAttribute("builtinId","0"); normalStyles.appendChild(normal);
            org.w3c.dom.Node before = null;
            for(var child=stylesRoot.getFirstChild();child!=null;child=child.getNextSibling()) if(Set.of("dxfs","tableStyles","colors","extLst").contains(Objects.toString(child.getLocalName(),""))) { before=child;break; }
            stylesRoot.insertBefore(normalStyles,before);
            var base = workbook.createCellStyle(); var font = workbook.createFont(); font.setFontName("Arial"); font.setFontHeightInPoints((short)10); base.setFont(font); base.setVerticalAlignment(VerticalAlignment.CENTER);
            var header = workbook.createCellStyle(); header.cloneStyleFrom(base); header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex()); header.setFillPattern(FillPatternType.SOLID_FOREGROUND); var headerFont = workbook.createFont(); headerFont.setFontName("Arial"); headerFont.setFontHeightInPoints((short)10); headerFont.setBold(true); headerFont.setColor(IndexedColors.WHITE.getIndex()); header.setFont(headerFont); header.setWrapText(true);
            var money = workbook.createCellStyle(); money.cloneStyleFrom(base); money.setDataFormat(workbook.createDataFormat().getFormat("\"R$\" #,##0.00;[Red](\"R$\" #,##0.00);\"R$\" 0.00"));
            var percent = workbook.createCellStyle(); percent.cloneStyleFrom(base); percent.setDataFormat(workbook.createDataFormat().getFormat("0.00%;[Red](0.00%)"));
            var dateStyle = workbook.createCellStyle(); dateStyle.cloneStyleFrom(base); dateStyle.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
            var title = workbook.createCellStyle(); title.cloneStyleFrom(base); var titleFont = workbook.createFont(); titleFont.setFontName("Arial"); titleFont.setFontHeightInPoints((short)14); titleFont.setBold(true); title.setFont(titleFont);
            String name = request.kind().equals("sales") ? "Vendas" : "Estoque";
            var sheet = workbook.createSheet(name); sheet.setDisplayGridlines(false);
            cell(sheet.createRow(0),0,"M.camposoffroad — " + name,title);
            cell(sheet.createRow(1),0,mode.equals("none") ? "Sem filtro de período" : (mode.equals("sale") ? "Data da venda: " : "Data de entrada: ") + start + " a " + end,base);
            cell(sheet.createRow(2),0,"Resultado = venda efetiva − compra − todas as despesas vinculadas. Estimativas não são lucro realizado.",base);
            cell(sheet.createRow(3),0,"Valores na data da exportação. Custos vinculados posteriores à venda atualizam o resultado; despesas gerais não estão incluídas.",base);
            cell(sheet.createRow(4),0,"Gerado em " + ZonedDateTime.now(ZoneId.of("America/Sao_Paulo")).toString() + " | Busca: " + query + " | Situação: " + text(request.status()),base);
            String[] columns = {"ID do veículo","Modelo","Placa","Ano","KM","Data de entrada","Data da venda","Compra (R$)","Despesas vinculadas (R$)","Custo total (R$)","Preço anunciado (R$)","Venda efetiva (R$)","Resultado por veículo (R$)","Margem realizada (%)","Resultado estimado (R$)","Margem estimada (%)","Situação no pátio","Tipo / canal","Cor","Chassi","Renavam","Pendência","Status MC","Status","Loja de compra","Situação do cálculo","Observação"};
            var headings = sheet.createRow(6); headings.setHeightInPoints(32);
            for (int i=0;i<columns.length;i++) cell(headings,i,columns[i],header);
            var catalogs = new HashMap<String,Map<String,String>>();
            for (String module : List.of("pendencias","status_mc_options","status_options","purchase_store_options")) {
                var values = new HashMap<String,String>();
                for (var option : (List<Map<String,Object>>)snapshot.get(module)) values.put(text(option.get("code")),text(option.get("name")));
                catalogs.put(module,values);
            }
            BigDecimal totalPurchase = BigDecimal.ZERO, totalExpenses = BigDecimal.ZERO, totalSale = BigDecimal.ZERO, totalResult = BigDecimal.ZERO;
            int realized=0, incomplete=0, estimated=0, rowNumber=7;
            for (var car : selection) {
                var f = (Map<String,Object>)car.get("financials");
                var row = sheet.createRow(rowNumber++); row.setHeightInPoints(24);
                Object[] values = {text(car.get("id")),car.get("model"),car.get("plate"),text(car.get("year")),car.get("km"),date(VehicleFinance.field(car,"purchaseDate","purchase_date")),date(f.get("saleDate")),f.get("purchase"),f.get("expenses"),f.get("totalCost"),f.get("advertisedPrice"),f.get("salePrice"),f.get("result"),percentage(f.get("margin")),f.get("estimatedResult"),percentage(f.get("estimatedMargin")),statusLabel(text(car.get("status"))),typeLabel(text(car.get("type"))),car.get("color"),text(car.get("chassis")),text(car.get("renavam")),label(car.get("documentStatus"),catalogs.get("pendencias"),"Sem pendência"),label(car.get("statusMc"),catalogs.get("status_mc_options"),"Não informado"),label(car.get("customStatus"),catalogs.get("status_options"),"Não informado"),label(car.get("purchaseStore"),catalogs.get("purchase_store_options"),"Não informado"),stateLabel(text(f.get("state"))),f.get("note")};
                for (int i=0;i<values.length;i++) cell(row,i,values[i],i==5||i==6 ? dateStyle : i==13||i==15 ? percent : i>=7&&i<=14 ? money : base);
                if ("realized".equals(f.get("state"))) { realized++; totalPurchase=totalPurchase.add((BigDecimal)f.get("purchase")); totalExpenses=totalExpenses.add((BigDecimal)f.get("expenses")); totalSale=totalSale.add((BigDecimal)f.get("salePrice")); totalResult=totalResult.add((BigDecimal)f.get("result")); }
                else if ("incomplete".equals(f.get("state"))) incomplete++; else estimated++;
            }
            for(int i=0;i<5;i++) { sheet.addMergedRegion(new CellRangeAddress(i,i,0,columns.length-1)); sheet.getRow(i).setHeightInPoints(i==0?28:22); }
            sheet.createFreezePane(2,7); sheet.setAutoFilter(new CellRangeAddress(6,Math.max(6,rowNumber-1),0,columns.length-1));
            for (int i=0;i<columns.length;i++) sheet.setColumnWidth(i,(i==1?38:i==26?65:i==19?24:i==21||i==24?28:i>=7&&i<=15?22:20)*256);
            sheet.setColumnWidth(2,14*256); sheet.setColumnWidth(3,14*256); sheet.setColumnWidth(4,12*256);
            var summary = workbook.createSheet("Resumo"); summary.setDisplayGridlines(false); summary.setColumnWidth(0,70*256); summary.setColumnWidth(1,28*256);
            cell(summary.createRow(0),0,"M.camposoffroad — Resumo da exportação",title);
            Object[][] totals = {{"Veículos selecionados",selection.size()},{"Vendas com resultado calculável",realized},{"Veículos com estimativa (não realizada)",estimated},{"Veículos com dados inconsistentes / incompletos",incomplete},{"Subtotal de compras das vendas calculáveis",totalPurchase},{"Subtotal de despesas das vendas calculáveis",totalExpenses},{"Subtotal de vendas calculáveis",totalSale},{"Subtotal de resultado realizado calculável",totalResult},{"Margem consolidada das vendas calculáveis",percentage(VehicleFinance.margin(totalResult,totalSale))}};
            for(int i=0;i<totals.length;i++){var row=summary.createRow(i+2);cell(row,0,totals[i][0],base);cell(row,1,totals[i][1],i==8?percent:i>=4?money:base);}
            cell(summary.createRow(13),0,"Subtotal calculável: considera somente operações completas, sem somar estimativas ou tratar dados ausentes como zero.",base);
            cell(summary.createRow(14),0,"Margem consolidada = soma dos resultados calculáveis ÷ soma das vendas calculáveis.",base);
            cell(summary.createRow(15),0,"Custos atualizados na emissão; o arquivo é uma fotografia dos dados e não altera os registros do sistema.",base);
            for(int i=13;i<=15;i++) { summary.addMergedRegion(new CellRangeAddress(i,i,0,1)); summary.getRow(i).getCell(0).getCellStyle(); var noteStyle=workbook.createCellStyle();noteStyle.cloneStyleFrom(base);noteStyle.setWrapText(true);summary.getRow(i).getCell(0).setCellStyle(noteStyle);summary.getRow(i).setHeightInPoints(34); }
            workbook.setActiveSheet(0); workbook.write(bytes); return bytes.toByteArray();
        }
    }
    private static BigDecimal percentage(Object value) { return value instanceof BigDecimal n ? n.movePointLeft(2) : null; }
    private static String label(Object code, Map<String,String> catalog, String blank) { if(code==null||text(code).isBlank()||text(code).equals("none"))return blank;return catalog.getOrDefault(text(code),"Opção não localizada"); }
    private static String stateLabel(String state) { return switch(state){case "realized"->"Realizado";case "estimated"->"Estimativa";default->"Revisar dados";}; }
    private static String statusLabel(String status) { return switch(status){case "disponivel"->"Disponível";case "vendido"->"Vendido";case "preparacao"->"Em preparação";case "reservado"->"Reservado";default->status;}; }
    private static String typeLabel(String type) { return switch(type){case "varejo", "convencional"->"Varejo";case "repasse"->"Repasse";case "outros"->"Outros";default->type;}; }
    private static void cell(Row row, int column, Object value, CellStyle style) {
        var cell = row.createCell(column); cell.setCellStyle(style);
        if(value==null) return;
        if(value instanceof LocalDate d) cell.setCellValue(java.sql.Date.valueOf(d));
        else if(value instanceof Number n) cell.setCellValue(n.doubleValue());
        else cell.setCellValue(text(value));
    }
}

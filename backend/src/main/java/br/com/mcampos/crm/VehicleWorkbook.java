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
    record Request(String kind, List<String> vehicleIds, Map<String,String> period, String query, String status, List<String> columns, String previewHash) {
        Request(String kind, List<String> ids, Map<String,String> period, String query, String status) { this(kind,ids,period,query,status,null,null); }
    }
    record Column(String key, String label, String type) {}
    record Preview(List<Column> columns, List<List<Object>> rows, List<String> vehicleIds, int total, String hash) {}
    private static final String[] KEYS = {"id","model","plate","year","km","entryDate","saleDate","purchase","expenses","totalCost","advertisedPrice","salePrice","profit","margin","estimatedProfit","estimatedMargin","yardStatus","channel","color","chassis","renavam","pending","statusMc","status","purchaseStore","calculation","note","buyer","buyerDocument","seller","sellerDocument"};
    private static String columnType(int index) { return index==5||index==6 ? "date" : index==13||index==15 ? "percent" : index>=7&&index<=14 ? "money" : index==4 ? "number" : "text"; }
    private static List<Integer> selectedColumns(List<String> keys) {
        if(keys==null)return java.util.stream.IntStream.range(0,KEYS.length).boxed().toList();
        if(keys.isEmpty()||keys.size()>KEYS.length||new HashSet<>(keys).size()!=keys.size()||!Arrays.asList(KEYS).containsAll(keys))throw CrmService.bad("Selecione colunas válidas, sem repetições.");
        return keys.stream().map(k->Arrays.asList(KEYS).indexOf(k)).toList();
    }
    private record Table(List<Column> columns, List<List<Object>> rows, List<String> ids, List<Map<String,Object>> cars, String hash) {}
    private final DesktopService desktop;
    VehicleWorkbook(DesktopService desktop) { this.desktop = desktop; }
    private static String text(Object value) { return Objects.toString(value,""); }
    private static LocalDate date(Object value) { try { return LocalDate.parse(text(value)); } catch (Exception e) { return null; } }
    @SuppressWarnings("unchecked")
    private Table prepare(Request request) throws IOException {
        selectedColumns(request == null ? null : request.columns());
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
        String[] headings = {"ID do veículo","Modelo","Placa","Ano","KM","Data de entrada","Data da venda","Compra (R$)","Despesas vinculadas (R$)","Custo total (R$)","Preço anunciado (R$)","Venda efetiva (R$)","Lucro após despesas (R$)","Margem realizada (%)","Resultado estimado (R$)","Margem estimada (%)","Situação no pátio","Tipo / canal","Cor","Chassi","Renavam","Pendência","Status MC","Status","Loja de compra","Situação do cálculo","Observação","Comprador","CPF/CNPJ do comprador","Empresa vendedora","CNPJ da empresa vendedora"};
            var catalogs = new HashMap<String,Map<String,String>>();
            for (String module : List.of("pendencias","status_mc_options","status_options","purchase_store_options")) {
                var values = new HashMap<String,String>();
                for (var option : (List<Map<String,Object>>)snapshot.get(module)) values.put(text(option.get("code")),text(option.get("name")));
                catalogs.put(module,values);
            }
            var salesByCar = new HashMap<String,List<Map<String,Object>>>();
            for (var sale : (List<Map<String,Object>>)snapshot.get("vendas")) {
                String carId = text(VehicleFinance.field(sale,"carId","car_id"));
                salesByCar.computeIfAbsent(carId,k -> new ArrayList<>()).add(sale);
            }
            var companies = (List<Map<String,Object>>)snapshot.get("company_cnpjs");
        var rows = new ArrayList<List<Object>>();
        for(var car:selection) {
                var f = (Map<String,Object>)car.get("financials");
                // Read the actual linked sale, never a default company or a buyer matched by name.
                var linkedSales = salesByCar.getOrDefault(text(car.get("id")),List.of());
                Map<String,Object> sale = linkedSales.size() == 1 ? linkedSales.getFirst() : Map.of();
                String sellerCnpj = text(VehicleFinance.field(sale,"sellerCnpj","seller_cnpj"));
                String companyName = companyName(sellerCnpj,companies);
                Object[] values = {text(car.get("id")),car.get("model"),car.get("plate"),text(car.get("year")),car.get("km"),date(VehicleFinance.field(car,"purchaseDate","purchase_date")),date(f.get("saleDate")),f.get("purchase"),f.get("expenses"),f.get("totalCost"),f.get("advertisedPrice"),f.get("salePrice"),f.get("result"),percentage(f.get("margin")),f.get("estimatedResult"),percentage(f.get("estimatedMargin")),statusLabel(text(car.get("status"))),typeLabel(text(car.get("type"))),car.get("color"),text(car.get("chassis")),text(car.get("renavam")),label(car.get("documentStatus"),catalogs.get("pendencias"),"Sem pendência"),label(car.get("statusMc"),catalogs.get("status_mc_options"),"Não informado"),label(car.get("customStatus"),catalogs.get("status_options"),"Não informado"),label(car.get("purchaseStore"),catalogs.get("purchase_store_options"),"Não informado"),stateLabel(text(f.get("state"))),f.get("note"),text(sale.get("client")),text(VehicleFinance.field(sale,"clientDocument","client_document")),companyName,sellerCnpj};
            rows.add(Arrays.asList(values));
        }
        var columns = new ArrayList<Column>();
        for(int i=0;i<KEYS.length;i++)columns.add(new Column(KEYS[i],headings[i],columnType(i)));
        var ids=selection.stream().map(c->text(c.get("id"))).toList();
        // Hash canonical values, not ZIP bytes or client-supplied financial amounts.
        String canonical=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsString(Arrays.asList(ids,rows));
        String hash;
        try { hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
        return new Table(columns,rows,ids,selection,hash);
    }
    @SuppressWarnings("unchecked")
    Preview preview(Request request) throws IOException {
        if(request==null||!"sales".equals(request.kind()))throw CrmService.bad("Selecione vendas do período.");
        var period=request.period()==null?Map.<String,String>of():request.period();
        LocalDate start=date(period.get("start")),end=date(period.get("end"));
        if(!"sale".equals(period.get("mode"))||start==null||end==null||start.isAfter(end))throw CrmService.bad("Informe um período válido de vendas.");
        var cars=(List<Map<String,Object>>)desktop.snapshot().get("estoque");
        var ids=cars.stream().filter(c->c.get("trashedAt")==null&&"vendido".equals(c.get("status"))).filter(c->{
            var f=(Map<String,Object>)c.get("financials");var d=date(f.get("saleDate"));return d!=null&&!d.isBefore(start)&&!d.isAfter(end);
        }).map(c->text(c.get("id"))).toList();
        var table=prepare(new Request("sales",ids,period,"","vendido",null,null));
        return new Preview(table.columns(),table.rows().stream().limit(100).toList(),table.ids(),table.rows().size(),table.hash());
    }
    byte[] export(Request request) throws IOException {
        var table=prepare(request);
        if(request.previewHash()!=null&&!request.previewHash().equals(table.hash()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Os dados mudaram. Atualize a prévia antes de baixar.");
        var indices=selectedColumns(request.columns());
        var selection=table.cars();
        try (var workbook = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var stylesheet = workbook.getStylesSource().getCTStylesheet();
            var stylesRoot = stylesheet.getDomNode();
            var document = stylesRoot.getOwnerDocument();
            String namespace = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
            var normalStyles = document.createElementNS(namespace,"cellStyles"); normalStyles.setAttribute("count","1");
            var normal = document.createElementNS(namespace,"cellStyle"); normal.setAttribute("name","Normal"); normal.setAttribute("xfId","0"); normal.setAttribute("builtinId","0"); normalStyles.appendChild(normal);
            org.w3c.dom.Node before = null;
            for(var child=stylesRoot.getFirstChild();child!=null;child=child.getNextSibling()) if(Set.of("dxfs","tableStyles","colors","extLst").contains(Objects.toString(child.getLocalName(),""))) { before=child;break; }
            stylesRoot.insertBefore(normalStyles,before);
            // Keep the workbook visually plain; formats below only identify numeric and date values.
            var base = workbook.getCellStyleAt(0);
            var header = base;
            var money = workbook.createCellStyle(); money.setDataFormat(workbook.createDataFormat().getFormat("0.00"));
            var percent = workbook.createCellStyle(); percent.setDataFormat(workbook.createDataFormat().getFormat("0.00%"));
            var dateStyle = workbook.createCellStyle(); dateStyle.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
            String name = request.kind().equals("sales") ? "Vendas" : "Estoque";
            var sheet = workbook.createSheet(name);
            var headings = sheet.createRow(0);
            for(int i=0;i<indices.size();i++)cell(headings,i,table.columns().get(indices.get(i)).label(),header);
            BigDecimal totalPurchase = BigDecimal.ZERO, totalExpenses = BigDecimal.ZERO, totalSale = BigDecimal.ZERO, totalResult = BigDecimal.ZERO;
            int realized=0, incomplete=0, estimated=0, rowNumber=1;
            for (var car : selection) {
                var f = (Map<String,Object>)car.get("financials");
                var row = sheet.createRow(rowNumber++);
                var values=table.rows().get(rowNumber-2);
                for(int i=0;i<indices.size();i++) {
                    int source=indices.get(i);
                    cell(row,i,values.get(source),source==5||source==6 ? dateStyle : source==13||source==15 ? percent : source>=7&&source<=14 ? money : base);
                }
                if ("realized".equals(f.get("state"))) { realized++; totalPurchase=totalPurchase.add((BigDecimal)f.get("purchase")); totalExpenses=totalExpenses.add((BigDecimal)f.get("expenses")); totalSale=totalSale.add((BigDecimal)f.get("salePrice")); totalResult=totalResult.add((BigDecimal)f.get("result")); }
                else if ("incomplete".equals(f.get("state"))) incomplete++; else estimated++;
            }
            sheet.setAutoFilter(new CellRangeAddress(0,Math.max(0,rowNumber-1),0,indices.size()-1));
            for(int i=0;i<indices.size();i++)sheet.setColumnWidth(i,(indices.get(i)==1||indices.get(i)==27||indices.get(i)==29?38:indices.get(i)==26?65:24)*256);
            if(request.columns()==null) {
            var summary = workbook.createSheet("Resumo"); summary.setColumnWidth(0,70*256); summary.setColumnWidth(1,28*256);
            cell(summary.createRow(0),0,"M.camposoffroad — Resumo da exportação",base);
            Object[][] totals = {{"Veículos selecionados",selection.size()},{"Vendas com resultado calculável",realized},{"Veículos com estimativa (não realizada)",estimated},{"Veículos com dados inconsistentes / incompletos",incomplete},{"Subtotal de compras das vendas calculáveis",totalPurchase},{"Subtotal de despesas das vendas calculáveis",totalExpenses},{"Subtotal de vendas calculáveis",totalSale},{"Subtotal de resultado realizado calculável",totalResult},{"Margem consolidada das vendas calculáveis",percentage(VehicleFinance.margin(totalResult,totalSale))}};
            for(int i=0;i<totals.length;i++){var row=summary.createRow(i+2);cell(row,0,totals[i][0],base);cell(row,1,totals[i][1],i==8?percent:i>=4?money:base);}
            cell(summary.createRow(13),0,"Subtotal calculável: considera somente operações completas, sem somar estimativas ou tratar dados ausentes como zero.",base);
            cell(summary.createRow(14),0,"Margem consolidada = soma dos resultados calculáveis ÷ soma das vendas calculáveis.",base);
            cell(summary.createRow(15),0,"Custos atualizados na emissão; o arquivo é uma fotografia dos dados e não altera os registros do sistema.",base);
            }
            workbook.setActiveSheet(0); workbook.write(bytes); return bytes.toByteArray();
        }
    }
    private static String companyName(String cnpj, List<Map<String,Object>> companies) {
        String key = cnpj.replaceAll("[^0-9]","");
        if (key.isBlank()) return "";
        var names = new LinkedHashSet<String>();
        for (var company : companies) if (key.equals(text(company.get("cnpj")).replaceAll("[^0-9]",""))) {
            String name = text(company.get("name")).trim(); if (!name.isBlank()) names.add(name);
        }
        return names.size() == 1 ? names.iterator().next() : "";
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

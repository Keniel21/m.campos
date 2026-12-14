package br.com.mcampos.crm;

import java.io.IOException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"desktop","web"})
@RequestMapping("/api/desktop/crm/reports")
class VehicleWorkbookController {
    private final VehicleWorkbook reports;
    VehicleWorkbookController(VehicleWorkbook reports) { this.reports = reports; }
    @PostMapping("/vehicles/preview")
    ResponseEntity<VehicleWorkbook.Preview> preview(@RequestBody VehicleWorkbook.Request body) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reports.preview(body));
    }
    @PostMapping("/vehicles.xlsx")
    ResponseEntity<byte[]> export(@RequestBody VehicleWorkbook.Request body) throws IOException {
        byte[] bytes = reports.export(body);
        String filename = ("sales".equals(body.kind()) ? "mcampos-vendas-" : "mcampos-estoque-") + java.time.LocalDate.now(java.time.ZoneId.of("America/Sao_Paulo")) + ".xlsx";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename).build().toString())
            .header("X-Content-Type-Options","nosniff").cacheControl(CacheControl.noStore()).body(bytes);
    }
}

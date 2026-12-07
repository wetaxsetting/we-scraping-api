package com.kosign.wecms.domain.weinvoice.catalog;

import com.kosign.wecms.domain.weinvoice.catalog.CatalogWorkbook.ExportFile;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Catalogue Excel files (record weinvoice-ledger-catalog-v1-2-2026-12-02): headers match the web import reader. */
class CatalogWorkbookTest {

    private static Sheet sheet(ExportFile f) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(f.content())).getSheetAt(0);
    }

    @Test
    void accountListHasTitleSubtitleHeaderAndRows() throws Exception {
        ExportFile f = CatalogWorkbook.accounts("Cty A", "0101", LedgerStandard.chart());
        assertThat(f.fileName()).isEqualTo("Danh_muc_tai_khoan_0101.xlsx");
        Sheet s = sheet(f);
        assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("DANH SÁCH HỆ THỐNG TÀI KHOẢN");
        assertThat(s.getRow(1).getCell(0).getStringCellValue()).isEqualTo("Cty A — MST 0101");
        assertThat(s.getRow(2).getCell(1).getStringCellValue()).isEqualTo("Số tài khoản");
        assertThat(s.getLastRowNum()).isEqualTo(2 + 233);
        assertThat(s.getRow(3).getCell(0).getNumericCellValue()).isEqualTo(1d);
    }

    @Test
    void itemListUsesUnitNamesAndTheImportHeader() throws Exception {
        Item it = new Item("1", "HH00001", "Bút", "goods", "HH", "7", "10", "yes", "156", "6321", "5111", "5211",
                "5213", "5212", List.of(), "", "", "", "", List.of(), false, null, null);
        Sheet s = sheet(CatalogWorkbook.items("0101", List.of(it), Map.of("7", "Cái")));
        assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Mã (*)");
        assertThat(s.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Hàng hoá");
        assertThat(s.getRow(1).getCell(4).getStringCellValue()).isEqualTo("Cái");
        assertThat(s.getRow(1).getCell(6).getStringCellValue()).isEqualTo("Có");
        assertThat(s.getRow(1).getCell(16).getStringCellValue()).isEqualTo("Ngừng sử dụng");
    }

    @Test
    void unitListAndTemplates() throws Exception {
        Sheet u = sheet(CatalogWorkbook.units("0101", List.of(new Unit("1", "Cái", "", "Pcs", true, 0))));
        assertThat(u.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Pcs");
        assertThat(sheet(CatalogWorkbook.itemsTemplate()).getLastRowNum()).isEqualTo(1);
        assertThat(sheet(CatalogWorkbook.accountsTemplate()).getRow(3).getCell(1).getStringCellValue()).isEqualTo("6427");
    }
}

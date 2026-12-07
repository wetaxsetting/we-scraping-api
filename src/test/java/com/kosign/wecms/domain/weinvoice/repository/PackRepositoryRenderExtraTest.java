package com.kosign.wecms.domain.weinvoice.repository;

import com.kosign.wecms.domain.weinvoice.repository.PackRepository.RenderExtra;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** Extras of the server-rendered copy, read from the engine columns the same way as the invoice detail. */
class PackRepositoryRenderExtraTest {

    @Test
    void xmlFeesDiscountAndRelatedInvoice() {
        RenderExtra e = PackRepository.renderExtra(2,
                "[{\"ten\":\"Phí bảo hiểm\",\"tien\":\"15000\"},{\"ten\":\"Phí cầu đường\",\"tien\":5000}]",
                new BigDecimal("20000"), new BigDecimal("3000"),
                "{\"tinh_chat\":\"1\",\"ky_hieu\":\"1C26TAA\",\"so_hd\":\"123\",\"ngay_lap\":\"2026-09-05\",\"ghi_chu\":\"Sai giá\"}",
                null, null, null);

        assertThat(e.fees()).containsExactly(new RenderExtra.Fee("Phí bảo hiểm", new BigDecimal("15000")),
                new RenderExtra.Fee("Phí cầu đường", new BigDecimal("5000")));
        assertThat(e.fee()).isEqualByComparingTo("20000");
        assertThat(e.tradeDiscount()).isEqualByComparingTo("3000");
        assertThat(e.related()).isEqualTo(
                new RenderExtra.Related("replaces", "1", "C26TAA", "123", "2026-09-05", "Sai giá"));
    }

    @Test
    void adjustmentFromGdtListWithoutXml() {
        RenderExtra e = PackRepository.renderExtra(3, null, null, null, null, "1", "K26TBB", "7");

        assertThat(e.fees()).isEmpty();
        assertThat(e.related()).isEqualTo(new RenderExtra.Related("adjusts", "1", "K26TBB", "7", null, null));
    }

    @Test
    void tchdon2IsAnAdjustmentWhateverTheStatus() {
        RenderExtra e = PackRepository.renderExtra(1, null, null, null,
                "{\"tinh_chat\":2,\"ky_hieu_mau\":\"1\",\"ky_hieu\":\"C26TAA\",\"so_hd\":\"9\"}", null, null, null);

        assertThat(e.related().relation()).isEqualTo("adjusts");
    }

    @Test
    void plainInvoiceHasNothing() {
        assertThat(PackRepository.renderExtra(1, null, null, null, null, null, null, null).isEmpty()).isTrue();
    }
}

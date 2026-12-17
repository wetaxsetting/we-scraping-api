package com.kosign.wecms.domain.weinvoice.account;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** UI Spec v1.4 §3.23 rules that need no database. */
class AccountRulesTest {

    @Test
    void id_4to64_ofLettersDigitsAndDotUnderscoreAtDash() {
        assertThat(AccountRules.validId("ketoan01")).isTrue();
        assertThat(AccountRules.validId("a.b_c-d@e.vn")).isTrue();
        assertThat(AccountRules.validId("abc")).isFalse();
        assertThat(AccountRules.validId("a".repeat(65))).isFalse();
        assertThat(AccountRules.validId("kế toán")).isFalse();
        assertThat(AccountRules.validId("a b c d")).isFalse();
    }

    @Test
    void password_lengthThreeOfFourKinds_andNotTheIdOrEmailName() {
        assertThat(AccountRules.passwordOk("Hoadon#2026", "ketoan01", "an@example.com")).isTrue();
        assertThat(AccountRules.passwordOk("hoadon2026", "ketoan01", "an@example.com")).as("2 kinds").isFalse();
        assertThat(AccountRules.passwordOk("Hd#1", "x", null)).as("too short").isFalse();
        assertThat(AccountRules.passwordOk("A1!" + "a".repeat(62), "x", null)).as("65 chars").isFalse();
        assertThat(AccountRules.passwordOk("Ketoan01!", "ketoan01", null)).as("contains id").isFalse();
        assertThat(AccountRules.passwordOk("Nguyenvana#1", "x", "nguyenvana@example.com")).as("contains e-mail name").isFalse();
    }

    @Test
    void phoneAndTaxId() {
        assertThat(AccountRules.normPhone("+84 901-234.567")).isEqualTo("0901234567");
        assertThat(AccountRules.validPhone("0901 234 567")).isTrue();
        assertThat(AccountRules.validPhone("12345")).isFalse();
        assertThat(AccountRules.validTaxId("0101243150")).isTrue();
        assertThat(AccountRules.validTaxId("0101243150-001")).isTrue();
        assertThat(AccountRules.validTaxId("")).as("optional").isTrue();
        assertThat(AccountRules.validTaxId("12345")).isFalse();
    }

    @Test
    void masking_keepsTheStartAndTheEnd() {
        assertThat(AccountRules.maskId("ketoan01")).isEqualTo("ke*****1");
        assertThat(AccountRules.maskEmail("nguyen.van.a@example.com")).isEqualTo("ng*********a@ex****e.com");
        assertThat(AccountRules.maskEmail("ab@cd.vn")).isEqualTo("a*@c*.vn");
    }

    @Test
    void idCandidates_areValidIds_startingWithTheEmailName() {
        assertThat(AccountRules.idCandidates("new.user@example.com"))
                .startsWith("new.user", "new.user1")
                .allSatisfy(id -> assertThat(AccountRules.validId(id)).isTrue());
    }
}

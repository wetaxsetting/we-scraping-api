package com.kosign.wecms.domain.weinvoice.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/auth/signup} body (UI Spec v1.4 §3.23). Wire: {@code user_id, email, user_nm, clph_no,
 * cmpn_nm, cmpn_mst, user_pw, agree}. {@code user_id} blank = the e-mail. Format rules are checked in
 * {@link WeInvoiceAccountService} so they answer with their own message codes.
 */
public record SignupRequest(
        @Size(max = 64) String userId,
        @NotBlank @Size(max = 200) String email,
        @NotBlank @Size(max = 100) String userNm,
        @NotBlank @Size(max = 100) String userPw,
        @NotBlank @Size(max = 30) String clphNo,
        @Size(max = 200) String cmpnNm,
        @Size(max = 14) String cmpnMst,
        Boolean agree) {

    @Override
    public String toString() {
        // Never print the password.
        return "SignupRequest[userId=" + userId + ", userNm=" + userNm + "]";
    }
}

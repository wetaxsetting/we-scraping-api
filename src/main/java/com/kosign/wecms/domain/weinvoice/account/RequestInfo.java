package com.kosign.wecms.domain.weinvoice.account;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Browser and address of the current request, for the login history and the "Trình duyệt" line of the security
 * e-mails (UI Spec v1.4 §3.23). Read from the bound servlet request so the login signature stays unchanged.
 */
public final class RequestInfo {

    private RequestInfo() {
    }

    private static HttpServletRequest current() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
    }

    public static String userAgent() {
        HttpServletRequest r = current();
        return r == null ? null : r.getHeader("User-Agent");
    }

    public static String ip() {
        HttpServletRequest r = current();
        if (r == null) return null;
        String fwd = r.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) {
            int comma = fwd.indexOf(',');
            return (comma > 0 ? fwd.substring(0, comma) : fwd).trim();
        }
        return r.getRemoteAddr();
    }

    /** "Chrome · Windows" style label; "—" when unknown. */
    public static String browserName(String ua) {
        if (ua == null || ua.isBlank()) return "—";
        String b = ua.contains("Edg/") ? "Edge" : ua.contains("OPR/") ? "Opera" : ua.contains("Firefox/") ? "Firefox"
                : ua.contains("Chrome/") ? "Chrome" : ua.contains("Safari/") ? "Safari" : "Trình duyệt khác";
        String os = ua.contains("Windows") ? "Windows" : ua.contains("Android") ? "Android"
                : (ua.contains("iPhone") || ua.contains("iPad")) ? "iOS" : ua.contains("Mac OS") ? "macOS"
                : ua.contains("Linux") ? "Linux" : null;
        return os == null ? b : b + " · " + os;
    }

    public static String browserName() {
        return browserName(userAgent());
    }
}

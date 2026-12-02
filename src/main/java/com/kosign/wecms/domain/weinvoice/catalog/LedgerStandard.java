package com.kosign.wecms.domain.weinvoice.catalog;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Group;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import org.springframework.core.io.ClassPathResource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Standard data copied into an MST on first open (UI Spec v1.2 §3.16, §3.17): the 233 TT99 accounts
 * (resource {@code weinvoice/tt99-accounts.tsv}, generated from the prototype's {@code lib/accounts/tt99.ts}),
 * the 10 posting defaults, 5 item groups, 45 units, and the default accounts per item type.
 */
public final class LedgerStandard {

    public static final String TT99_RESOURCE = "weinvoice/tt99-accounts.tsv";

    /** Posting defaults — detail (leaf) accounts, as accounting software posts to the most detailed level. */
    public static final PostingDefaults DEFAULTS = new PostingDefaults(
            "6427", "156", "1331", "3311", "1311", "5111", "5113", "5211", "33311", "3388");

    /** Prototype posting key ↔ {@code winv_acnt_dflt.dflt_key}. */
    public static final Map<String, String> DEFAULT_KEY_DB = orderedMap(
            "service", "SERVICE", "goods", "GOODS", "vatIn", "VAT_IN", "payable", "PAYABLE",
            "receivable", "RECEIVABLE", "revenue", "REVENUE", "revenueSvc", "REVENUE_SVC",
            "salesDisc", "SALES_DISC", "vatOut", "VAT_OUT", "feeOut", "FEE_OUT");

    public static final List<String> ITEM_TYPES = List.of("goods", "service", "material", "product", "tool");
    public static final List<String> ACC_KEYS = List.of("invAcc", "expAcc", "revAcc", "discAcc", "allowAcc", "rtnAcc");
    public static final Set<String> VAT_RATES = Set.of("", "0", "5", "8", "10", "KCT", "KKKNT");
    public static final Set<String> TAX_RDC = Set.of("unknown", "yes", "no");

    /** §3.17 table: default accounts per item type, in {@link #ACC_KEYS} order. */
    public static final Map<String, List<String>> TYPE_DEFAULTS = Map.of(
            "goods", List.of("156", "6321", "5111", "5211", "5213", "5212"),
            "product", List.of("155", "6322", "5112", "5211", "5213", "5212"),
            "material", List.of("152", "6321", "5118", "5211", "5213", "5212"),
            "tool", List.of("153", "6321", "5118", "5211", "5213", "5212"),
            "service", List.of("", "6427", "5113", "5211", "5213", "5212"));

    public static final Map<String, String> TYPE_GROUP = Map.of(
            "goods", "HH", "service", "DV", "material", "NVL", "product", "TP", "tool", "CCDC");

    public static final List<Group> GROUPS = List.of(
            new Group("CCDC", "Công cụ dụng cụ", "CCDC", true, true, 0),
            new Group("DV", "Dịch vụ", "DV", true, true, 0),
            new Group("HH", "Hàng hoá", "HH", true, true, 0),
            new Group("NVL", "Nguyên vật liệu", "NVL", true, true, 0),
            new Group("TP", "Thành phẩm", "TP", true, true, 0));

    /** Common units (≈ AMIS) + spellings often seen on invoices: {name, description, aliases}. */
    public static final List<String[]> UNITS = List.of(
            u("Bao", "", ""), u("Bình", "", ""), u("Bộ", "", "Set"), u("Cái", "", "Pcs; PC; EA; Chiếc"), u("Cây", "", ""),
            u("Chai", "", "Bottle"), u("Chậu", "", ""), u("Chiếc", "", ""), u("cm", "Xentimét", ""), u("Cuộn", "", "Roll"),
            u("Cuốn", "", ""), u("Điếu", "", ""), u("dm", "Đêximét", ""), u("g", "Gam", "Gram; gr"), u("Giờ", "", "Hour; h"),
            u("Gói", "", "Pack"), u("Gói/Tháng", "", ""), u("Hộp", "", "Box"), u("Hũ", "", ""), u("Két", "", ""),
            u("Kg", "Kilôgam", "KGM; Kilogram; Kí"), u("Km", "Kilômét", ""), u("Lần", "", "Lượt"), u("Lít", "", "Lit; L"),
            u("Lô", "", "Lot"), u("Lon", "", "Can"), u("m", "Mét", "Mét; Met"), u("m2", "Mét vuông", "m²"),
            u("m3", "Mét khối", "m³"), u("ml", "Mililít", ""), u("Ngày", "", "Day"), u("Người", "", ""), u("Đôi", "", "Pair"),
            u("Phần", "", ""), u("Ram", "", ""), u("Suất", "", ""), u("Tấm", "", "Sheet"), u("Tấn", "", "Ton"),
            u("Tháng", "", "Month"), u("Thùng", "", "Carton; CTN"), u("Tờ", "", ""), u("Túi", "", "Bag"), u("Vé", "", "Ticket"),
            u("Viên", "", ""), u("Năm", "", "Year"));

    private static volatile List<Account> chart;

    private LedgerStandard() {
    }

    /** The standard chart (233 accounts, active, {@code std=true}, parents resolved). Cached, immutable. */
    public static List<Account> chart() {
        List<Account> c = chart;
        if (c == null) {
            synchronized (LedgerStandard.class) {
                if (chart == null) chart = List.copyOf(load());
                c = chart;
            }
        }
        return c;
    }

    /** Longest number in {@code nos} that is a strict prefix of {@code no}; {@code null} = level 1. */
    public static String parentOf(String no, Collection<String> nos) {
        for (int len = no.length() - 1; len >= 3; len--) {
            String p = no.substring(0, len);
            if (nos.contains(p)) return p;
        }
        return null;
    }

    private static List<Account> load() {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource(TT99_RESOURCE).getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                rows.add(line.split("\t", -1));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + TT99_RESOURCE, e);
        }
        Set<String> nos = new HashSet<>();
        rows.forEach(c -> nos.add(c[0]));
        List<Account> out = new ArrayList<>(rows.size());
        for (String[] c : rows) {
            out.add(new Account(c[0], c[2], parentOf(c[0], nos), c[1], "", false, "", false, c[3], c[4], true, true));
        }
        return out;
    }

    private static String[] u(String name, String desc, String aliases) {
        return new String[]{name, desc, aliases};
    }

    private static Map<String, String> orderedMap(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return java.util.Collections.unmodifiableMap(m);
    }
}

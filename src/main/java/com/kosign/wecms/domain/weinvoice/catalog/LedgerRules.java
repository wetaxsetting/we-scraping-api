package com.kosign.wecms.domain.weinvoice.catalog;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Conv;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.FieldError;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Group;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validation of the chart of accounts and the item catalogue (UI Spec v1.2 §3.16, §3.17) — pure functions over
 * the MST's current lists, so the services stay thin and the rules are unit-testable without a database.
 * Error keys are the prototype's i18n keys.
 */
public final class LedgerRules {

    private static final Pattern ACCOUNT_NO = Pattern.compile("^[0-9]{3,10}$");
    private static final Pattern GROUP_CODE = Pattern.compile("^[A-Z0-9_]{1,20}$");
    private static final Pattern PREFIX = Pattern.compile("^[A-Z0-9]{1,10}$");
    private static final Pattern ITEM_CODE = Pattern.compile("^\\S{1,25}$");

    private LedgerRules() {
    }

    /* ------------------------------------------------------------ accounts */

    /** Prototype {@code postable}: {@code ok | missing | inactive | parent}. */
    public static String postable(List<Account> chart, String no) {
        Account a = find(chart, no);
        if (a == null) return "missing";
        if (!a.active()) return "inactive";
        if (hasChildren(chart, no)) return "parent";
        return "ok";
    }

    public static Account find(List<Account> chart, String no) {
        if (no == null) return null;
        for (Account a : chart) if (a.no().equals(no)) return a;
        return null;
    }

    public static boolean hasChildren(List<Account> chart, String no) {
        for (Account a : chart) if (no.equals(a.parent())) return true;
        return false;
    }

    /** The account and all its descendants (by parent chain). */
    public static List<String> subtree(List<Account> chart, String no) {
        List<String> out = new ArrayList<>();
        out.add(no);
        for (int i = 0; i < out.size(); i++) {
            String p = out.get(i);
            for (Account a : chart) if (p.equals(a.parent())) out.add(a.no());
        }
        return out;
    }

    /**
     * Prototype {@code validate}: {@code no_required | name_required | no_format | duplicate | parent_missing |
     * parent_prefix | parent_self}, plus {@code has_children} when the number of an account with children changes
     * (its children would no longer start with it). {@code null} = valid.
     */
    public static String validateAccount(List<Account> chart, Account a, String original) {
        String no = trim(a.no());
        String orig = blankToNull(original);
        if (no.isEmpty()) return "no_required";
        if (trim(a.name()).isEmpty()) return "name_required";
        if (!ACCOUNT_NO.matcher(no).matches()) return "no_format";
        if (!no.equals(orig) && find(chart, no) != null) return "duplicate";
        String parent = blankToNull(a.parent());
        if (parent != null) {
            if (parent.equals(no) || parent.equals(orig)) return "parent_self";
            if (find(chart, parent) == null) return "parent_missing";
            if (!no.startsWith(parent) || no.length() <= parent.length()) return "parent_prefix";
        }
        if (orig != null && !orig.equals(no) && hasChildren(chart, orig)) return "has_children";
        return null;
    }

    /** The nature code {@code D | C | B | N} (case-insensitive), or {@code null} when blank / not recognised. */
    public static String natureCode(String nature) {
        if (nature == null || nature.isBlank()) return null;
        String n = nature.trim().toUpperCase(Locale.ROOT);
        return Set.of("D", "C", "B", "N").contains(n) ? n : null;
    }

    /** Fills defaults (nature D, track "") and trims; keeps {@code std} of the stored row. */
    public static Account normalize(Account a, boolean std) {
        String nature = a.nature() == null || a.nature().isBlank() ? "D" : a.nature().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("D", "C", "B", "N").contains(nature)) nature = "D";
        String track = a.track() == null ? "" : a.track().trim();
        if (!Set.of("", "customer", "supplier", "employee", "any").contains(track)) track = "";
        return new Account(trim(a.no()), trim(a.name()), blankToNull(a.parent()), nature, trim(a.desc()), a.fx(),
                track, a.trackBank(), trim(a.nameEn()), trim(a.nameKo()), a.active(), std);
    }

    /* ------------------------------------------------------------ groups */

    public static String validateGroup(List<Group> groups, Group g, String original) {
        String code = trim(g.code());
        String orig = blankToNull(original);
        if (code.isEmpty()) return "cat.err.code_required";
        if (!GROUP_CODE.matcher(code).matches()) return "cat.err.code_format";
        if (trim(g.name()).isEmpty()) return "cat.err.name_required";
        if (trim(g.name()).length() > 200) return "cat.err.too_long";
        String prefix = trim(g.prefix());
        if (!PREFIX.matcher(prefix).matches()) return "cat.err.prefix_format";
        for (Group o : groups) {
            if (o.code().equals(orig)) continue;
            if (o.code().equalsIgnoreCase(code)) return "cat.err.code_dup";
            if (o.prefix().equalsIgnoreCase(prefix)) return "cat.err.prefix_dup";
        }
        return null;
    }

    /* ------------------------------------------------------------ units */

    public static List<String> aliasList(String aliases) {
        List<String> out = new ArrayList<>();
        if (aliases == null) return out;
        for (String s : aliases.split(";")) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /**
     * {@code null} = valid; otherwise {key, a, u} (params may be null). Names are unique among names; a name or an
     * alias that is NEW or CHANGED compared with the stored unit ({@code u.id()} in {@code units}) must not equal
     * another unit's name or alias. Unchanged values are not re-checked: the standard list itself has "Cái" with
     * the alias "Chiếc" next to the unit "Chiếc" (as the prototype seed), and saving "Cái" must keep working.
     */
    public static String[] validateUnit(List<Unit> units, Unit u) {
        String name = trim(u.name());
        if (name.isEmpty()) return new String[]{"cat.err.unit_required", null, null};
        if (name.length() > 50) return new String[]{"cat.err.too_long", null, null};
        String key = lowerKey(name);
        Unit stored = null;
        for (Unit o : units) {
            if (u.id() != null && Objects.equals(o.id(), u.id())) stored = o;
        }
        for (Unit o : units) {
            if (Objects.equals(o.id(), u.id())) continue;
            if (lowerKey(o.name()).equals(key)) return new String[]{"cat.err.unit_dup", null, null};
        }
        if (stored == null || !lowerKey(stored.name()).equals(key)) {
            for (Unit o : units) {
                if (Objects.equals(o.id(), u.id())) continue;
                for (String oa : aliasList(o.aliases())) {
                    if (lowerKey(oa).equals(key)) return new String[]{"cat.err.alias_dup", name, o.name()};
                }
            }
        }
        Set<String> storedAliases = new HashSet<>();
        if (stored != null) aliasList(stored.aliases()).forEach(a -> storedAliases.add(lowerKey(a)));
        for (String a : aliasList(u.aliases())) {
            String ak = lowerKey(a);
            if (ak.equals(key)) return new String[]{"cat.err.alias_self", a, null};
            if (storedAliases.contains(ak)) continue;
            for (Unit o : units) {
                if (Objects.equals(o.id(), u.id())) continue;
                if (lowerKey(o.name()).equals(ak)) return new String[]{"cat.err.alias_dup", a, o.name()};
                for (String oa : aliasList(o.aliases())) {
                    if (lowerKey(oa).equals(ak)) return new String[]{"cat.err.alias_dup", a, o.name()};
                }
            }
        }
        return null;
    }

    /** Unit by name or alias (case-insensitive). */
    public static Unit findUnit(List<Unit> units, String text) {
        if (text == null || text.isBlank()) return null;
        String k = lowerKey(text);
        for (Unit u : units) if (lowerKey(u.name()).equals(k)) return u;
        for (Unit u : units) for (String a : aliasList(u.aliases())) if (lowerKey(a).equals(k)) return u;
        return null;
    }

    /* ------------------------------------------------------------ items */

    /** Next code for a group prefix: prefix + 5 digits after the largest number in use. */
    public static String nextCode(String prefix, List<String> codes) {
        Pattern p = Pattern.compile("^" + Pattern.quote(prefix) + "(\\d{5,})$", Pattern.CASE_INSENSITIVE);
        long max = 0;
        for (String c : codes) {
            if (c == null) continue;
            Matcher m = p.matcher(c);
            if (m.matches()) {
                try {
                    max = Math.max(max, Long.parseLong(m.group(1)));
                } catch (NumberFormatException ignored) {
                    // longer than a long — ignore, never reached with 25-char codes
                }
            }
        }
        return prefix + String.format("%05d", max + 1);
    }

    /** Item validation → field errors (prototype {@code validateItem}). */
    public static List<FieldError> validateItem(Item it, List<Item> items, List<Group> groups, List<Unit> units,
                                                List<Account> chart) {
        List<FieldError> errs = new ArrayList<>();
        if (trim(it.name()).isEmpty()) errs.add(FieldError.of("name", "cat.err.name_required"));
        else if (trim(it.name()).length() > 255) errs.add(FieldError.of("name", "cat.err.too_long"));
        String code = trim(it.code());
        if (code.isEmpty()) {
            errs.add(FieldError.of("code", "cat.err.code_required"));
        } else if (!ITEM_CODE.matcher(code).matches()) {
            errs.add(FieldError.of("code", "cat.err.item_code_format"));
        } else {
            for (Item o : items) {
                if (!Objects.equals(o.id(), it.id()) && o.code().equalsIgnoreCase(code)) {
                    errs.add(FieldError.of("code", "cat.err.code_dup"));
                    break;
                }
            }
        }
        if (!LedgerStandard.ITEM_TYPES.contains(it.type())) errs.add(FieldError.of("type", "cat.err.type_invalid"));
        String group = trim(it.group());
        if (group.isEmpty() || groups.stream().noneMatch(g -> g.code().equals(group))) {
            errs.add(FieldError.of("group", "cat.err.group_required"));
        }
        String unitId = blankToNull(it.unitId());
        if (unitId != null && units.stream().noneMatch(u -> u.id().equals(unitId))) {
            errs.add(FieldError.of("unitId", "cat.err.unit_required"));
        }
        if (!LedgerStandard.VAT_RATES.contains(it.vatRate() == null ? "" : it.vatRate())) {
            errs.add(FieldError.of("vatRate", "cat.err.vat_invalid"));
        }
        if (!LedgerStandard.TAX_RDC.contains(it.taxRdc() == null ? "unknown" : it.taxRdc())) {
            errs.add(FieldError.of("taxRdc", "cat.err.rdc_invalid"));
        }
        String[] accs = accounts(it);
        for (int i = 0; i < accs.length; i++) {
            if (accs[i].isEmpty()) continue;
            String st = postable(chart, accs[i]);
            if (!"ok".equals(st)) errs.add(FieldError.of(LedgerStandard.ACC_KEYS.get(i), "jn.acc_" + st));
        }
        List<Conv> convs = it.convs() == null ? List.of() : it.convs();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < convs.size(); i++) {
            Conv c = convs.get(i);
            String f = "conv" + i;
            String cu = blankToNull(c.unitId());
            if (unitId == null) errs.add(FieldError.of(f, "cat.err.conv_need_main"));
            else if (cu == null || units.stream().noneMatch(u -> u.id().equals(cu))) errs.add(FieldError.of(f, "cat.err.conv_unit"));
            else if (cu.equals(unitId)) errs.add(FieldError.of(f, "cat.err.conv_same"));
            else if (!seen.add(cu)) errs.add(FieldError.of(f, "cat.err.conv_dup"));
            else if (c.rate() == null || c.rate().compareTo(BigDecimal.ZERO) <= 0) errs.add(FieldError.of(f, "cat.err.conv_rate"));
        }
        return errs;
    }

    /** The item's 6 accounts in {@link LedgerStandard#ACC_KEYS} order (null → ""). */
    public static String[] accounts(Item it) {
        return new String[]{trim(it.invAcc()), trim(it.expAcc()), trim(it.revAcc()), trim(it.discAcc()),
                trim(it.allowAcc()), trim(it.rtnAcc())};
    }

    /** Fields that differ, for the change log (prototype {@code diffFields}). */
    public static List<String> diff(Item a, Item b) {
        List<String> out = new ArrayList<>();
        if (!Objects.equals(trim(a.code()), trim(b.code()))) out.add("code");
        if (!Objects.equals(trim(a.name()), trim(b.name()))) out.add("name");
        if (!Objects.equals(a.type(), b.type())) out.add("type");
        if (!Objects.equals(trim(a.group()), trim(b.group()))) out.add("group");
        if (!Objects.equals(blankToNull(a.unitId()), blankToNull(b.unitId()))) out.add("unitId");
        if (!Objects.equals(trim(a.vatRate()), trim(b.vatRate()))) out.add("vatRate");
        if (!Objects.equals(a.taxRdc(), b.taxRdc())) out.add("taxRdc");
        String[] aa = accounts(a);
        String[] ba = accounts(b);
        for (int i = 0; i < aa.length; i++) if (!aa[i].equals(ba[i])) out.add(LedgerStandard.ACC_KEYS.get(i));
        if (!Objects.equals(trim(a.buyDesc()), trim(b.buyDesc()))) out.add("buyDesc");
        if (!Objects.equals(trim(a.sellDesc()), trim(b.sellDesc()))) out.add("sellDesc");
        if (!Objects.equals(trim(a.desc()), trim(b.desc()))) out.add("desc");
        if (!Objects.equals(trim(a.sctGroup()), trim(b.sctGroup()))) out.add("sctGroup");
        if (!sameConvs(a.convs(), b.convs())) out.add("convs");
        if (a.active() != b.active()) out.add("active");
        return out;
    }

    private static boolean sameConvs(List<Conv> a, List<Conv> b) {
        List<Conv> x = a == null ? List.of() : a;
        List<Conv> y = b == null ? List.of() : b;
        if (x.size() != y.size()) return false;
        for (int i = 0; i < x.size(); i++) {
            Conv c = x.get(i);
            Conv d = y.get(i);
            if (!Objects.equals(c.unitId(), d.unitId()) || !Objects.equals(c.op(), d.op())
                    || !Objects.equals(trim(c.desc()), trim(d.desc()))
                    || (c.rate() == null ? d.rate() != null : d.rate() == null || c.rate().compareTo(d.rate()) != 0)) {
                return false;
            }
        }
        return true;
    }

    /* ------------------------------------------------------------ text */

    public static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    public static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Case-insensitive, whitespace-collapsed key (unit names keep their accents: "Lít" ≠ "Lit"). */
    public static String lowerKey(String s) {
        return trim(s).replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** Unaccented lower-case key (prototype {@code foldKey}) — used for search and type names on import. */
    public static String foldKey(String s) {
        String n = Normalizer.normalize(trim(s), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    public static Map<String, String> params(String k, String v) {
        return v == null ? Map.of() : Map.of(k, v);
    }
}

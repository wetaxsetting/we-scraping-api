package com.kosign.wecms.domain.weinvoice.common;

import java.util.List;
import java.util.Set;

/**
 * Whose data the signed-in user works on, and how far (UI Spec v1.4 §3.23, G5 sub-accounts).
 *
 * <p>An owner (every WeCMS user, every WeInvoice owner account) works on its own rows with every permission. A
 * sub-account works on its owner's rows, limited to the MSTs and permissions the owner gave it; a sub-account
 * without {@code view} sees no MST at all.
 *
 * @param msts   allowed MSTs of a sub-account; {@code null} for an owner (no limit)
 * @param perms  permissions of a sub-account; {@code null} for an owner (all)
 */
public record AccountScope(String userId, String ownerId, boolean sub, Set<String> msts, Set<String> perms) {

    /** The 8 permissions of §3.10. */
    public static final List<String> PERMS = List.of("view", "download", "sync", "upload", "tag", "check", "report", "connect");

    public static AccountScope owner(String userId) {
        return new AccountScope(userId, userId, false, null, null);
    }

    public boolean allowsMst(String mst) {
        return !sub || (perms.contains("view") && msts.contains(mst));
    }

    public boolean has(String perm) {
        return !sub || perms.contains(perm);
    }

    /** {@code owned} limited to the allowed MSTs (unchanged for an owner). */
    public List<String> filter(List<String> owned) {
        return sub ? owned.stream().filter(this::allowsMst).toList() : owned;
    }
}

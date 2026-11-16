/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * feature: inbox.multiselect
 * notifications picked in the Inbox (owner, 2026-11-16: "multi-select of … notifications
 * (mark them as read)"). Long press starts it, taps add or remove, the header marks them read or dismisses them; the
 * header's ⋮ marks the whole Inbox read. Pure (JVM-tested): which ids each action sends, in list order.
 */
public final class InboxSelection {
  private final LinkedHashSet<String> picked = new LinkedHashSet<>();

  public boolean isActive () {
    return !picked.isEmpty();
  }

  public int count () {
    return picked.size();
  }

  public boolean contains (String id) {
    return picked.contains(id);
  }

  /** Ticks or unticks; true when the item is now selected. */
  public boolean toggle (String id) {
    if (picked.remove(id)) return false;
    picked.add(id);
    return true;
  }

  /** Every listed item; false when they all were already. */
  public boolean selectAll (Collection<String> ids) {
    return picked.addAll(ids);
  }

  /** After a reload: items no longer listed (dismissed elsewhere) leave the selection. True when that ended it. */
  public boolean retain (Collection<String> ids) {
    boolean was = isActive();
    picked.retainAll(new HashSet<>(ids));
    return was && !isActive();
  }

  public void clear () {
    picked.clear();
  }

  /** The selected ids in [listed] order (an id selected but not listed goes last). */
  public List<String> ids (List<String> listed) {
    List<String> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (String id : listed) if (picked.contains(id) && seen.add(id)) out.add(id);
    for (String id : picked) if (seen.add(id)) out.add(id);
    return out;
  }

  /** Of [ids], those still unread (read[i] belongs to listed[i]): Mark as Read sends nothing for the rest. */
  public static List<String> unread (List<String> listed, List<Boolean> read, Collection<String> ids) {
    Set<String> want = new HashSet<>(ids);
    List<String> out = new ArrayList<>();
    for (int i = 0; i < listed.size(); i++) {
      if (want.contains(listed.get(i)) && !Boolean.TRUE.equals(read.get(i))) out.add(listed.get(i));
    }
    return out;
  }
}

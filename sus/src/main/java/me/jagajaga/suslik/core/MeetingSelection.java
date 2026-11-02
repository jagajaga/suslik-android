/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Meetings picked in the Meetings list to start a chat about them, as Telegram X selects chats or messages: a
 * long press starts the selection with that row, taps then add or remove rows, removing the last one ends it.
 * Kept in the order picked (the chat lists them so); at most {@link #MAX}, the gateway's limit.
 */
public final class MeetingSelection {
  public static final int MAX = 20;

  /** What a tap or long press did, for the header: open the counter, change it, close it, or refuse. */
  public enum Change { OPENED, COUNT, CLOSED, FULL, NONE }

  private final LinkedHashSet<String> ids = new LinkedHashSet<>();

  public boolean isActive () { return !ids.isEmpty(); }
  public int count () { return ids.size(); }
  public boolean contains (String id) { return ids.contains(id); }
  public List<String> ids () { return new ArrayList<>(ids); }

  /** Long press: starts the selection with this row; while selecting it acts like a tap. */
  public Change longPress (String id) {
    return isActive() ? toggle(id) : add(id);
  }

  /** Tap while selecting: adds or removes the row. Outside a selection nothing changes (the row opens). */
  public Change tap (String id) {
    return isActive() ? toggle(id) : Change.NONE;
  }

  private Change toggle (String id) {
    if (ids.remove(id)) return ids.isEmpty() ? Change.CLOSED : Change.COUNT;
    return add(id);
  }

  private Change add (String id) {
    if (id == null || id.isEmpty()) return Change.NONE;
    if (ids.size() >= MAX) return Change.FULL;
    boolean first = ids.isEmpty();
    ids.add(id);
    return first ? Change.OPENED : Change.COUNT;
  }

  /** The list reloaded: rows that are gone (deleted, filtered out by search) leave the selection. */
  public Change retain (Collection<String> present) {
    if (ids.isEmpty()) return Change.NONE;
    return ids.retainAll(present) ? (ids.isEmpty() ? Change.CLOSED : Change.COUNT) : Change.NONE;
  }

  /** The header's close button, Back, or a chat was started. */
  public void clear () { ids.clear(); }
}

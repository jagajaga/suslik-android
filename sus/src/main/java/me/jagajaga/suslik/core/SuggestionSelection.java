/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Folder suggestions picked in the Suggestions list (owner, 2026-11-16: "I want to be able to multi select suggestions
 * and do batch actions"). Long press starts it, taps add or remove, the header accepts them (each to its suggested
 * folder), moves their chats to one folder or a new one, or dismisses them. Pure (JVM-tested): the selection, what each
 * action sends to the gateway (the calls the one-by-one review sends, core/FolderReview), which rows go at once and
 * which come back when the gateway refuses some. The screen is app ui/SusFolderSuggestionsController.
 */
// feature: chats.folders.suggestions.multiselect
public final class SuggestionSelection {
  private final LinkedHashSet<String> picked = new LinkedHashSet<>();

  public boolean isActive () {
    return !picked.isEmpty();
  }

  public int count () {
    return picked.size();
  }

  public boolean contains (FolderReview.Item item) {
    return picked.contains(item.key());
  }

  /** Ticks or unticks; true when the item is now selected. */
  public boolean toggle (FolderReview.Item item) {
    if (picked.remove(item.key())) return false;
    picked.add(item.key());
    return true;
  }

  /** Every listed item; false when they all were already. */
  public boolean selectAll (List<FolderReview.Item> listed) {
    boolean changed = false;
    for (FolderReview.Item i : listed) changed |= picked.add(i.key());
    return changed;
  }

  /** After a reload: items no longer listed (decided elsewhere) leave the selection. True when that ended it. */
  public boolean retain (List<FolderReview.Item> listed) {
    boolean was = isActive();
    Set<String> keys = new HashSet<>();
    for (FolderReview.Item i : listed) keys.add(i.key());
    picked.retainAll(keys);
    return was && !isActive();
  }

  public void clear () {
    picked.clear();
  }

  /** The selected items in list order: what an action works on (one decided elsewhere meanwhile is not listed). */
  public List<FolderReview.Item> items (List<FolderReview.Item> listed) {
    List<FolderReview.Item> out = new ArrayList<>();
    for (FolderReview.Item i : listed) if (picked.contains(i.key())) out.add(i);
    return out;
  }

  // ------------------------------------------------------------------ what is selected

  /** A chat suggestion (a chat for a folder, a new folder with its chats): its chats can go to another folder. */
  public static boolean hasChats (FolderReview.Item item) {
    return item.chats().length > 0;
  }

  /** The chat suggestions of [items]: Move to folder and New folder work on these only. */
  public static List<FolderReview.Item> chatItems (List<FolderReview.Item> items) {
    List<FolderReview.Item> out = new ArrayList<>();
    for (FolderReview.Item i : items) if (hasChats(i)) out.add(i);
    return out;
  }

  /** How many of [items] are about folders themselves (a merge): a folder-moving action leaves them in the list. */
  public static int skipped (List<FolderReview.Item> items) {
    return items.size() - chatItems(items).size();
  }

  /** The chats of [items], each once, in list order: what goes into the chosen or the new folder. */
  public static long[] chats (List<FolderReview.Item> items) {
    LinkedHashSet<Long> ids = new LinkedHashSet<>();
    for (FolderReview.Item i : items) for (long id : i.chats()) ids.add(id);
    long[] out = new long[ids.size()];
    int k = 0;
    for (long id : ids) out[k++] = id;
    return out;
  }

  /** A folder's share of an Accept: its name as the tabs show it and how many chats go there. */
  public static final class Share {
    public final String folder;
    public final int chats;

    Share (String folder, int chats) {
      this.folder = folder;
      this.chats = chats;
    }
  }

  /** Where Accept puts the selected chats, folder by folder in list order (a merge moves no chat of its own). */
  public static List<Share> byFolder (SusFolders.View view, List<FolderReview.Item> items) {
    Map<String, Integer> count = new LinkedHashMap<>();
    for (FolderReview.Item i : chatItems(items)) {
      String name = FolderReview.folderName(view, i);
      Integer was = count.get(name);
      count.put(name, (was == null ? 0 : was) + i.chats().length);
    }
    List<Share> out = new ArrayList<>();
    for (Map.Entry<String, Integer> e : count.entrySet()) out.add(new Share(e.getKey(), e.getValue()));
    return out;
  }

  // ------------------------------------------------------------------ what each action sends

  /** One gateway call. */
  public static final class Call {
    public final String method, path, body;

    Call (String method, String path, String body) {
      this.method = method;
      this.path = path;
      this.body = body;
    }

    @Override public String toString () {
      return method + " " + path + (body == null ? "" : " " + body);
    }
  }

  /** One item's calls, sent in order; the item is refused when one of them fails (the rest of it is not sent). */
  public static final class Step {
    public final FolderReview.Item item;
    public final List<Call> calls;

    Step (FolderReview.Item item, List<Call> calls) {
      this.item = item;
      this.calls = calls;
    }
  }

  private static Call decideCall (FolderReview.Item item, boolean accept) {
    return new Call("POST", "/api/v1/folders/suggestions/" + item.suggestion.id + "/" + (accept ? "accept" : "dismiss"), FolderReview.decideBody(item));
  }

  /** Accept (each to its suggested folder) or Dismiss: one decision per item, a merge included. */
  public static List<Step> decide (List<FolderReview.Item> items, boolean accept) {
    List<Step> out = new ArrayList<>();
    for (FolderReview.Item i : items) out.add(new Step(i, Collections.singletonList(decideCall(i, accept))));
    return out;
  }

  /**
   * Move to folder: every chat suggestion's chats go into [folderId] as the owner's own change (the gateway's manual
   * add, which the AI never undoes), then the suggestion is answered "not there", exactly as Folder ▾ in the review:
   * the chat is not suggested for that folder again. A chat suggested for the chosen folder itself is accepted.
   * Suggestions about folders (a merge) get no step.
   */
  public static List<Step> move (SusFolders.View view, int folderId, List<FolderReview.Item> items) {
    SusFolders.Folder f = view != null ? view.folder(folderId) : null;
    List<Step> out = new ArrayList<>();
    for (FolderReview.Item i : chatItems(items)) {
      List<Call> calls = new ArrayList<>();
      if (i.isAdd() && i.suggestion.folderId == folderId) {
        calls.add(decideCall(i, true));
      } else {
        for (long chat : i.chats()) {
          if (f != null && f.chatIds.contains(chat)) continue;
          calls.add(new Call("PUT", "/api/v1/folders/" + folderId + "/chats/" + chat, null));
        }
        calls.add(decideCall(i, false));
      }
      out.add(new Step(i, calls));
    }
    return out;
  }

  /** New folder: POST /api/v1/folders with every selected chat, each once (one call, before [afterNewFolder]). */
  public static Call newFolder (String title, String emoji, List<FolderReview.Item> items) {
    return new Call("POST", "/api/v1/folders", FolderReview.newFolderBody(title, emoji, chats(chatItems(items))));
  }

  /** New folder, once it is made: each chat suggestion is answered, as New… in the review does. */
  public static List<Step> afterNewFolder (List<FolderReview.Item> items) {
    return decide(chatItems(items), false);
  }

  // ------------------------------------------------------------------ rows

  /** The list at once, before the gateway answers: without the items the action was sent for. */
  public static List<FolderReview.Item> without (List<FolderReview.Item> listed, List<FolderReview.Item> sent) {
    return rollback(listed, sent, Collections.<String>emptySet());
  }

  /** The list once the gateway answered: the refused items are back where they were, the others stay gone. */
  public static List<FolderReview.Item> rollback (List<FolderReview.Item> before, List<FolderReview.Item> sent, Collection<String> refused) {
    Set<String> gone = new HashSet<>();
    for (FolderReview.Item i : sent) if (!refused.contains(i.key())) gone.add(i.key());
    List<FolderReview.Item> out = new ArrayList<>();
    for (FolderReview.Item i : before) if (!gone.contains(i.key())) out.add(i);
    return out;
  }

  /** The refused ones of [sent], in list order: the toast names them. */
  public static List<FolderReview.Item> refused (List<FolderReview.Item> sent, Collection<String> refused) {
    List<FolderReview.Item> out = new ArrayList<>();
    for (FolderReview.Item i : sent) if (refused.contains(i.key())) out.add(i);
    return out;
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.List;

/**
 * Asynchronous view of suslik-gateway. Callbacks may run on any thread; the engine
 * moves them onto its own thread before touching state.
 */
public interface SusBackend {
  interface Callback<T> {
    void onResult (T result, SusException error);
  }

  interface EventListener {
    void onChatUpdated (SusModel.ChatInfo chat);
    void onChatDeleted (long chatId);
    /** New or changed message; for a streaming bot reply this repeats with growing text. */
    void onMessage (SusModel.MessageInfo message);
    void onTyping (long chatId, boolean active);
    /** Connection to the live stream changed. */
    void onConnectionState (boolean connected);
    /** Server says the token is no longer valid. */
    void onLoggedOut ();
  }

  void login (String password, String totp, String deviceName, Callback<SusModel.Session> callback);

  void listChats (Callback<List<SusModel.ChatInfo>> callback);

  void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> callback);

  void sendText (long chatId, String clientId, String text, Callback<SusModel.MessageInfo> callback);

  void createChat (String title, Callback<SusModel.ChatInfo> callback);

  void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> callback);

  void deleteChat (long chatId, Callback<Void> callback);

  void markRead (long chatId, long messageId);

  void startEvents (EventListener listener);

  void logout ();

  void close ();
}

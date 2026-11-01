/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * File created on 07/03/2018
 */
package org.thunderdog.challegram.ui;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;

/** Suslik: no in-app map for Telegram locations (Google Maps is gone); what to open in an external map app. */
public final class MapController {
  private MapController () { }

  public static class Args {
    public double latitude, longitude;
    public String title, address;
    public @Nullable TdApi.Message message;
    public long messageExpiresAt;

    public boolean navigateBackOnStop;
    public long locationOwnerChatId;
    public boolean isFaded;

    public long chatId;
    public TdApi.MessageTopic topicId;

    public Args (double latitude, double longitude) {
      this.latitude = latitude;
      this.longitude = longitude;
    }

    public Args (double latitude, double longitude, @Nullable TdApi.Message message) {
      this.latitude = latitude;
      this.longitude = longitude;
      this.message = message;
      if (message != null) {
        messageExpiresAt = SystemClock.uptimeMillis() + (long) ((TdApi.MessageLiveLocation) message.content).expiresIn * 1000l;
      }
    }

    public Args setNavigateBackOnStop (boolean navigate) {
      this.navigateBackOnStop = navigate;
      return this;
    }

    public Args setChatId (long chatId, TdApi.MessageTopic messageTopicId) {
      this.chatId = chatId;
      this.topicId = messageTopicId;
      return this;
    }

    public Args setLocationOwnerChatId (long chatId) {
      this.locationOwnerChatId = chatId;
      return this;
    }

    public Args setIsFaded (boolean isFaded) {
      this.isFaded = isFaded;
      return this;
    }
  }
}

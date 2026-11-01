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
 */
package org.thunderdog.challegram.util;

import androidx.annotation.IntDef;
import androidx.annotation.Nullable;

import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.BuildConfig;
import org.thunderdog.challegram.unsorted.AppContext;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

import me.vkryl.android.AppInstallationUtil;
import me.vkryl.core.reference.ReferenceList;

/**
 * Suslik: updates come from the gateway (me.jagajaga.suslik.ui.SusUpdater). Telegram X's Google Play and
 * Telegram channel flows are gone; this stays inert for the screens that read its state.
 */
public class AppUpdater {
  public interface Listener {
    void onAppUpdateStateChanged (@State int state, @State int oldState, boolean isApk);
    default void onAppUpdateDownloadProgress (long bytesDownloaded, long totalBytesToDownload) { }
  }

  @Retention(RetentionPolicy.SOURCE)
  @IntDef({
    State.NONE,
    State.CHECKING,
    State.AVAILABLE,
    State.DOWNLOADING,
    State.READY_TO_INSTALL,
    State.INSTALLING
  })
  public @interface State {
    int NONE = 0; // No info whether there's an update
    int CHECKING = 1; // Checking whether there's any update
    int AVAILABLE = 2; // Available, but doing nothing
    int DOWNLOADING = 3; // Downloading an update
    int READY_TO_INSTALL = 4; // Update is downloaded and is ready to be installed
    int INSTALLING = 5;
  }

  @Retention(RetentionPolicy.SOURCE)
  @IntDef({
    FlowType.NONE,
    FlowType.TELEGRAM_CHANNEL,
    FlowType.GOOGLE_PLAY
  })
  public @interface FlowType {
    int
      NONE = 0,
      TELEGRAM_CHANNEL = 1,
      GOOGLE_PLAY = 2;
  }

  private final ReferenceList<Listener> listeners = new ReferenceList<>();

  public AppUpdater (BaseActivity context) { }

  @State
  public int state () {
    return State.NONE;
  }

  @FlowType
  public int flowType () {
    return FlowType.NONE;
  }

  public long totalBytesToDownload () {
    return 0;
  }

  @Nullable
  public String displayVersion () {
    return null;
  }

  @Nullable
  public String commit () {
    return null;
  }

  public long bytesDownloaded () {
    return 0;
  }

  public void addListener (Listener listener) {
    listeners.add(listener);
  }

  public void removeListener (Listener listener) {
    listeners.remove(listener);
  }

  public void checkForUpdates () { }

  public static AppInstallationUtil.PublicMarketUrls publicMarketUrls () {
    return new AppInstallationUtil.PublicMarketUrls(
      BuildConfig.DOWNLOAD_URL,
      BuildConfig.GOOGLE_PLAY_URL,
      BuildConfig.GALAXY_STORE_URL,
      BuildConfig.HUAWEI_APPGALLERY_URL,
      BuildConfig.AMAZON_APPSTORE_URL
    );
  }

  public static AppInstallationUtil.DownloadUrl getDownloadUrl (@Nullable String serverSuggestedDownloadUrl) {
    @AppInstallationUtil.InstallerId int installerId = AppInstallationUtil.getInstallerId(AppContext.get());
    AppInstallationUtil.PublicMarketUrls publicMarketUrls = publicMarketUrls();
    return publicMarketUrls.toDownloadUrl(installerId, serverSuggestedDownloadUrl);
  }

  public void offerUpdate () { }

  public void downloadUpdate () { }

  public void installUpdate () { }
}

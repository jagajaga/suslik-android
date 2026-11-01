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
 * File created on 01/12/2016
 */
package org.thunderdog.challegram.helper;

import android.content.Context;
import android.location.Location;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.unsorted.Settings;

import org.thunderdog.challegram.util.ActivityPermissionResult;

/**
 * Suslik: the app has no location permission and no Google location services, so every request reports failure.
 * The API stays for the Telegram X code that still calls it (inline bots, live location, sunset schedule).
 */
public class LocationHelper {
  public interface LocationCallback {
    void onLocationResult (int errorCode, @Nullable Location location);
  }

  public interface LocationPermissionRequester {
    void requestPermissions (boolean skipAlert, Runnable onCancel, ActivityPermissionResult handler);
  }

  public static LocationHelper requestLocation (BaseActivity context, long timeout, boolean allowResolution, boolean needBackground, final @NonNull LocationCallback callback) {
    final LocationHelper helper = new LocationHelper(context, new LocationChangeListener() {
      @Override
      public void onLocationResult (LocationHelper context, @NonNull String arg, @Nullable Location location) {
        callback.onLocationResult(ERROR_CODE_NONE, location);
      }

      @Override
      public void onLocationRequestFailed (LocationHelper context, int errorCode, @NonNull String arg, Location savedLocation) {
        callback.onLocationResult(errorCode, savedLocation);
      }
    }, true, needBackground);
    helper.receiveLocation("", null, timeout, allowResolution);
    return helper;
  }

  public interface LocationChangeListener {
    void onLocationResult (LocationHelper context, @NonNull String arg, @Nullable Location location);
    void onLocationRequestFailed (LocationHelper context, int errorCode, @NonNull String arg, @Nullable Location savedLocation);
  }

  public static final int ERROR_CODE_NONE = 0;
  public static final int ERROR_CODE_PERMISSION = -1;
  public static final int ERROR_CODE_RESOLUTION = -2;
  public static final int ERROR_CODE_TIMEOUT = -3;
  public static final int ERROR_CODE_UNKNOWN = -4;
  public static final int ERROR_CODE_PERMISSION_CANCEL = -5;

  private final LocationChangeListener listener;
  private boolean cancelled;

  public LocationHelper (Context context, LocationChangeListener listener, boolean allowCached, boolean needBackground) {
    this.listener = listener;
  }

  public void setPermissionRequester (LocationPermissionRequester permissionRequester) { }

  public void checkLocationPermission (@NonNull String arg, @Nullable BaseActivity activity) {
    fail(arg);
  }

  public void receiveLocation (@NonNull String arg, @Nullable BaseActivity activity, long timeout, boolean allowResolution) {
    fail(arg);
  }

  public void receiveLocation (@NonNull String arg, @Nullable BaseActivity activity, long timeout, boolean allowResolution, boolean skipPermissionAlert) {
    fail(arg);
  }

  private void fail (String arg) {
    cancelled = false;
    UI.post(() -> {
      if (!cancelled) {
        listener.onLocationRequestFailed(this, ERROR_CODE_UNKNOWN, arg, null);
      }
    });
  }

  public void cancel () {
    cancelled = true;
  }

  public static Location getLastKnownLocation (Context context, boolean allowGoogleClient) {
    Settings.LastLocation lastLocation = Settings.instance().getLastKnownLocation();
    if (lastLocation != null) {
      Location location = new Location("network");
      location.setLatitude(lastLocation.latitude);
      location.setLongitude(lastLocation.longitude);
      location.setAccuracy(lastLocation.zoomOrAccuracy);
      return location;
    }
    return null;
  }

  public void destroy () {
    cancelled = true;
  }
}

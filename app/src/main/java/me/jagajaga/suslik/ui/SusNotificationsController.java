/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.view.View;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.base.SettingView;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.ui.ListItem;
import org.thunderdog.challegram.ui.RecyclerViewController;
import org.thunderdog.challegram.ui.SettingsAdapter;
import org.thunderdog.challegram.v.CustomRecyclerView;

import java.util.ArrayList;
import java.util.List;

import me.jagajaga.suslik.notify.SusNotifier;

/**
 * Suslik's notification settings. Replies are notified by {@link SusNotifier}, not by Telegram
 * X's TDLib pipeline, so this page drives the notifier: on/off, reply text, the background
 * connection, in-chat sounds, and links to the Android pages that own sound, vibration and style.
 */
public class SusNotificationsController extends RecyclerViewController<Void> implements View.OnClickListener {
  public SusNotificationsController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  @Override
  public int getId () {
    return R.id.controller_suslikNotifications;
  }

  @Override
  public CharSequence getName () {
    return SusStrings.get(SusStrings.NOTIFICATIONS);
  }

  private SettingsAdapter adapter;
  private boolean blocked;

  @Override
  protected void onCreateView (Context context, CustomRecyclerView recyclerView) {
    adapter = new SettingsAdapter(this) {
      @Override
      protected void setValuedSetting (ListItem item, SettingView view, boolean isUpdate) {
        int id = item.getId();
        Context c = context();
        if (id == R.id.btn_suslikNotifyEnabled) {
          view.getToggler().setRadioEnabled(SusNotifier.isEnabled(c), isUpdate);
        } else if (id == R.id.btn_suslikNotifyPreview) {
          view.getToggler().setRadioEnabled(SusNotifier.isPreviewEnabled(c), isUpdate);
        } else if (id == R.id.btn_suslikNotifyBackground) {
          view.getToggler().setRadioEnabled(SusNotifier.isKeepConnected(c), isUpdate);
        } else if (id == R.id.btn_suslikNotifyPush) {
          view.setData(SusStrings.get(SusStrings.NOTIFY_PUSH_VALUE));
        } else if (id == R.id.btn_inApp_chatSounds) {
          view.getToggler().setRadioEnabled(tdlib.notifications().areInAppChatSoundsEnabled(), isUpdate);
        }
      }
    };
    blocked = isBlocked();
    adapter.setItems(buildItems(), false);
    recyclerView.setAdapter(adapter);
  }

  private boolean isBlocked () {
    NotificationManager nm = context().getSystemService(NotificationManager.class);
    return nm != null && !nm.areNotificationsEnabled();
  }

  @Override
  public void onFocus () {
    super.onFocus();
    // Coming back from Android's pages: the block state may have changed.
    boolean nowBlocked = isBlocked();
    if (adapter != null && nowBlocked != blocked) {
      blocked = nowBlocked;
      adapter.setItems(buildItems(), false);
    }
  }

  private List<ListItem> buildItems () {
    List<ListItem> items = new ArrayList<>();
    items.add(new ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL));
    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    if (blocked) {
      items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikNotifyBlocked, R.drawable.baseline_error_24, SusStrings.get(SusStrings.NOTIFY_BLOCKED), false).setTextColorId(ColorId.textNegative));
      items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
      items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    }
    items.add(new ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikNotifyEnabled, 0, SusStrings.get(SusStrings.NOTIFY_ENABLED), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR_FULL));
    items.add(new ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikNotifyPreview, 0, SusStrings.get(SusStrings.NOTIFY_PREVIEW), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR_FULL));
    items.add(new ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_inApp_chatSounds, 0, SusStrings.get(SusStrings.NOTIFY_IN_CHAT), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));

    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikNotifySound, 0, SusStrings.get(SusStrings.NOTIFY_SOUND_STYLE), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR_FULL));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikNotifySystem, 0, SusStrings.get(SusStrings.NOTIFY_SYSTEM), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.NOTIFY_SOUND_STYLE_HINT), false));

    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    if (me.jagajaga.suslik.notify.SusPush.isActive(context())) {
      // Google push works: the background connection is only a fallback for phones without it.
      items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikNotifyPush, 0, SusStrings.get(SusStrings.NOTIFY_PUSH), false));
      items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
      items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.NOTIFY_PUSH_HINT), false));
    } else {
      items.add(new ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikNotifyBackground, 0, SusStrings.get(SusStrings.NOTIFY_BACKGROUND), false));
      items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
      items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.NOTIFY_BACKGROUND_HINT), false));
    }
    return items;
  }

  @Override
  public void onClick (View v) {
    int id = v.getId();
    Context c = context();
    if (id == R.id.btn_suslikNotifyEnabled) {
      SusNotifier.setEnabled(c, adapter.toggleView(v));
    } else if (id == R.id.btn_suslikNotifyPreview) {
      SusNotifier.setPreviewEnabled(c, adapter.toggleView(v));
    } else if (id == R.id.btn_inApp_chatSounds) {
      tdlib.notifications().toggleInAppChatSoundsEnabled();
      adapter.updateValuedSettingById(R.id.btn_inApp_chatSounds);
    } else if (id == R.id.btn_suslikNotifyBackground) {
      SusNotifier.setKeepConnected(c, adapter.toggleView(v));
    } else if (id == R.id.btn_suslikNotifySound) {
      open(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName())
        .putExtra(Settings.EXTRA_CHANNEL_ID, SusNotifier.CHANNEL_MESSAGES));
    } else if (id == R.id.btn_suslikNotifySystem || id == R.id.btn_suslikNotifyBlocked) {
      open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName()));
    }
  }

  private void open (Intent intent) {
    try {
      context().startActivity(intent);
    } catch (ActivityNotFoundException | SecurityException e) {
      try {
        context().startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context().getPackageName(), null)));
      } catch (RuntimeException ignored) { }
    }
  }
}

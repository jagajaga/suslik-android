/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.view.View;
import android.widget.Toast;

import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONObject;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.base.SettingView;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.ui.ListItem;
import org.thunderdog.challegram.ui.RecyclerViewController;
import org.thunderdog.challegram.ui.SettingsAdapter;
import org.thunderdog.challegram.ui.SettingsThemeController;
import org.thunderdog.challegram.v.CustomRecyclerView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import me.jagajaga.suslik.core.SusFunctions;

/**
 * Suslik's settings: the account, server, passkeys, signed-in devices, appearance, cache,
 * version/updates and sign-out. Replaces Telegram X's Telegram-account settings screen.
 */
public class SusSettingsController extends RecyclerViewController<Void> implements View.OnClickListener {
  public SusSettingsController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  @Override
  public int getId () {
    return R.id.controller_suslikSettings;
  }

  @Override
  public CharSequence getName () {
    return SusStrings.get(SusStrings.SETTINGS);
  }

  private SettingsAdapter adapter;
  private String account = "", server = "", cacheSize = "";
  private JSONArray passkeys = new JSONArray(), devices = new JSONArray();
  private boolean loaded;

  @Override
  protected void onCreateView (Context context, CustomRecyclerView recyclerView) {
    adapter = new SettingsAdapter(this) {
      @Override
      protected void setValuedSetting (ListItem item, SettingView view, boolean isUpdate) {
        int id = item.getId();
        if (id == R.id.btn_suslikAccount) {
          view.setData(loaded ? account : SusStrings.get(SusStrings.LOADING));
        } else if (id == R.id.btn_suslikServer) {
          view.setData(server);
        } else if (id == R.id.btn_suslikNotifications) {
      navigateTo(new SusNotificationsController(context, tdlib));
    } else if (id == R.id.btn_suslikCache) {
          view.setData(cacheSize);
        } else if (id == R.id.btn_suslikVersion) {
          view.setData(versionName());
        } else if (id == R.id.btn_suslikPasskeyItem || id == R.id.btn_suslikDevice) {
          view.setData(item.getStringValue());
        }
      }
    };
    buildCells();
    recyclerView.setAdapter(adapter);
    load();
  }

  private String versionName () {
    try {
      PackageInfo info = context().getPackageManager().getPackageInfo(context().getPackageName(), 0);
      return info.versionName + " (" + info.getLongVersionCode() + ")";
    } catch (Exception e) {
      return "";
    }
  }

  private static String date (long unixSeconds) {
    if (unixSeconds <= 0) return "";
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(new Date(unixSeconds * 1000L));
  }

  private void api (String method, String path, String body, ApiResult result) {
    tdlib.client().send(new SusFunctions.Api(method, path, body), r -> UI.post(() -> {
      if (isDestroyed()) return;
      if (r instanceof TdApi.Text) {
        try {
          result.onJson(new JSONObject(((TdApi.Text) r).text));
        } catch (Exception e) {
          UI.showToast(e.getMessage(), Toast.LENGTH_SHORT);
        }
      } else if (r instanceof TdApi.Error) {
        UI.showToast(((TdApi.Error) r).message, Toast.LENGTH_LONG);
      }
    }));
  }

  private interface ApiResult {
    void onJson (JSONObject json) throws Exception;
  }

  private boolean focusedOnce;

  @Override
  public void onFocus () {
    super.onFocus();
    if (focusedOnce) {
      loadCacheSize(); // back from Storage, which may have cleared it
    }
    focusedOnce = true;
  }

  private void loadCacheSize () {
    api("GET", "local:cache-size", null, json -> {
      cacheSize = String.format(Locale.ROOT, "%.1f MB", json.optLong("bytes") / 1048576.0);
      adapter.updateValuedSettingById(R.id.btn_suslikCache);
    });
  }

  private void load () {
    tdlib.client().send(new SusFunctions.GetServerUrl(), r -> UI.post(() -> {
      if (r instanceof TdApi.Text && !isDestroyed()) {
        server = ((TdApi.Text) r).text;
        adapter.updateValuedSettingById(R.id.btn_suslikServer);
      }
    }));
    api("GET", "/api/v1/me", null, json -> {
      account = json.optString("account", json.optJSONObject("owner") != null ? json.getJSONObject("owner").optString("name") : "");
      loaded = true;
      adapter.updateValuedSettingById(R.id.btn_suslikAccount);
    });
    api("GET", "/api/v1/passkeys", null, json -> {
      passkeys = json.optJSONArray("passkeys") != null ? json.getJSONArray("passkeys") : new JSONArray();
      buildCells();
    });
    api("GET", "/api/v1/devices", null, json -> {
      devices = json.optJSONArray("devices") != null ? json.getJSONArray("devices") : new JSONArray();
      buildCells();
    });
    loadCacheSize();
  }

  private void buildCells () {
    if (adapter == null) return;
    List<ListItem> items = new ArrayList<>();
    items.add(new ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL));

    items.add(new ListItem(ListItem.TYPE_HEADER, 0, 0, SusStrings.get(SusStrings.ACCOUNT), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikAccount, R.drawable.baseline_account_circle_24, SusStrings.get(SusStrings.USERNAME), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikServer, R.drawable.baseline_storage_24, SusStrings.get(SusStrings.SERVER_LABEL), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));

    items.add(new ListItem(ListItem.TYPE_HEADER, 0, 0, SusStrings.get(SusStrings.PASSKEYS), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    for (int i = 0; i < passkeys.length(); i++) {
      JSONObject pk = passkeys.optJSONObject(i);
      if (pk == null) continue;
      items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikPasskeyItem, R.drawable.baseline_vpn_key_24, pk.optString("name", "Passkey"), false)
        .setStringValue(SusStrings.get(SusStrings.ADDED) + date(pk.optLong("created_at")))
        .setData(pk.optString("id")));
      items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    }
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikPasskey, R.drawable.baseline_add_24, SusStrings.get(SusStrings.ADD_PASSKEY), false).setTextColorId(ColorId.textNeutral));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    if (passkeys.length() == 0) {
      items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.NO_PASSKEYS), false));
    }

    if (devices.length() > 0) {
      items.add(new ListItem(ListItem.TYPE_HEADER, 0, 0, SusStrings.get(SusStrings.DEVICES), false));
      items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
      for (int i = 0; i < devices.length(); i++) {
        JSONObject d = devices.optJSONObject(i);
        if (d == null) continue;
        if (i > 0) items.add(new ListItem(ListItem.TYPE_SEPARATOR));
        boolean current = d.optBoolean("current");
        String value = current ? SusStrings.get(SusStrings.THIS_DEVICE) : SusStrings.get(SusStrings.LAST_SEEN) + date(d.optLong("last_seen_at"));
        items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikDevice, R.drawable.baseline_devices_other_24, d.optString("name", "Android"), false)
          .setStringValue(value)
          .setLongId(current ? -1 : d.optLong("id")));
      }
      items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    }

    items.add(new ListItem(ListItem.TYPE_HEADER, 0, 0, SusStrings.get(SusStrings.APP), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikAppearance, R.drawable.baseline_palette_24, SusStrings.get(SusStrings.APPEARANCE), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikInterface, R.drawable.baseline_extension_24, SusStrings.get(SusStrings.INTERFACE), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikNotifications, R.drawable.baseline_notifications_24, SusStrings.get(SusStrings.NOTIFICATIONS), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikCache, R.drawable.baseline_data_usage_24, SusStrings.get(SusStrings.STORAGE), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikVersion, R.drawable.baseline_info_24, SusStrings.get(SusStrings.VERSION), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikUpdate, R.drawable.baseline_system_update_24, SusStrings.get(SusStrings.CHECK_UPDATES), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));

    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikSignOut, R.drawable.baseline_logout_24, SusStrings.get(SusStrings.SIGN_OUT), false).setTextColorId(ColorId.textNegative));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, "Суслик is based on Telegram X (GNU GPL v3). It talks only to your own server.", false));
    adapter.setItems(items, false);
  }

  @Override
  public void onClick (View v) {
    int id = v.getId();
    Object tag = v.getTag();
    ListItem item = tag instanceof ListItem ? (ListItem) tag : null;
    if (id == R.id.btn_suslikPasskey) {
      SusPasskeys.register(this);
    } else if (id == R.id.btn_suslikPasskeyItem && item != null && item.getData() instanceof String) {
      String pkId = (String) item.getData();
      showOptions(SusStrings.get(SusStrings.REMOVE_PASSKEY), new int[] {R.id.btn_delete, R.id.btn_cancel},
        new String[] {org.thunderdog.challegram.core.Lang.getString(R.string.Delete), org.thunderdog.challegram.core.Lang.getString(R.string.Cancel)},
        new int[] {OptionColor.RED, OptionColor.NORMAL}, new int[] {R.drawable.baseline_delete_24, R.drawable.baseline_cancel_24}, (itemView, optionId) -> {
          if (optionId == R.id.btn_delete) api("DELETE", "/api/v1/passkeys/" + android.net.Uri.encode(pkId), null, json -> load());
          return true;
        });
    } else if (id == R.id.btn_suslikDevice && item != null && item.getLongId() > 0) {
      long deviceId = item.getLongId();
      showOptions(SusStrings.get(SusStrings.SIGN_OUT_DEVICE), new int[] {R.id.btn_delete, R.id.btn_cancel},
        new String[] {SusStrings.get(SusStrings.SIGN_OUT), org.thunderdog.challegram.core.Lang.getString(R.string.Cancel)},
        new int[] {OptionColor.RED, OptionColor.NORMAL}, new int[] {R.drawable.baseline_logout_24, R.drawable.baseline_cancel_24}, (itemView, optionId) -> {
          if (optionId == R.id.btn_delete) api("DELETE", "/api/v1/devices/" + deviceId, null, json -> load());
          return true;
        });
    } else if (id == R.id.btn_suslikAppearance) {
      navigateTo(new SettingsThemeController(context, tdlib));
    } else if (id == R.id.btn_suslikInterface) {
      SettingsThemeController c = new SettingsThemeController(context, tdlib);
      c.setArguments(new SettingsThemeController.Args(SettingsThemeController.MODE_INTERFACE_OPTIONS));
      navigateTo(c);
    } else if (id == R.id.btn_suslikCache) {
      navigateTo(new SusStorageController(context, tdlib));
    } else if (id == R.id.btn_suslikUpdate) {
      SusUpdater.check(this, true);
    } else if (id == R.id.btn_suslikSignOut) {
      showOptions(SusStrings.get(SusStrings.SIGN_OUT_CONFIRM), new int[] {R.id.btn_delete, R.id.btn_cancel},
        new String[] {SusStrings.get(SusStrings.SIGN_OUT), org.thunderdog.challegram.core.Lang.getString(R.string.Cancel)},
        new int[] {OptionColor.RED, OptionColor.NORMAL}, new int[] {R.drawable.baseline_logout_24, R.drawable.baseline_cancel_24}, (itemView, optionId) -> {
          if (optionId == R.id.btn_delete) tdlib.signOut();
          return true;
        });
    }
  }
}

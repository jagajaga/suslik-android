/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.Context;
import android.view.View;
import android.widget.Toast;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.base.SettingView;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibFilesManager;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.ui.ListItem;
import org.thunderdog.challegram.ui.RecyclerViewController;
import org.thunderdog.challegram.ui.SettingsAdapter;
import org.thunderdog.challegram.v.CustomRecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import me.jagajaga.suslik.core.SusFunctions;

/**
 * Suslik's storage page: what downloaded files take on this device, clearing them, and when
 * files download by themselves. Replaces Telegram X's Data and Storage screens.
 */
public class SusStorageController extends RecyclerViewController<Void> implements View.OnClickListener {
  public SusStorageController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  @Override
  public int getId () {
    return R.id.controller_suslikStorage;
  }

  @Override
  public CharSequence getName () {
    return SusStrings.get(SusStrings.STORAGE);
  }

  private static final int[] LIMITS = {
    TdlibFilesManager.DOWNLOAD_LIMIT_5MB, TdlibFilesManager.DOWNLOAD_LIMIT_15MB, TdlibFilesManager.DOWNLOAD_LIMIT_50MB,
    TdlibFilesManager.DOWNLOAD_LIMIT_100MB, TdlibFilesManager.DOWNLOAD_LIMIT_500MB, TdlibFilesManager.DOWNLOAD_LIMIT_NONE
  };
  private static final int[] LIMIT_IDS = {
    R.id.btn_suslikLimit5, R.id.btn_suslikLimit15, R.id.btn_suslikLimit50,
    R.id.btn_suslikLimit100, R.id.btn_suslikLimit500, R.id.btn_suslikLimitNone
  };

  private SettingsAdapter adapter;
  private String used = "";
  private boolean clearing;

  @Override
  protected void onCreateView (Context context, CustomRecyclerView recyclerView) {
    adapter = new SettingsAdapter(this) {
      @Override
      protected void setValuedSetting (ListItem item, SettingView view, boolean isUpdate) {
        int id = item.getId();
        if (id == R.id.btn_suslikStorageUsed) {
          view.setData(used.isEmpty() ? SusStrings.get(SusStrings.LOADING) : used);
        } else if (id == R.id.btn_suslikAutoDownload) {
          view.setData(modeName(tdlib.files().getSuslikAutoDownloadMode()));
        } else if (id == R.id.btn_suslikAutoDownloadLimit) {
          view.setData(limitName(tdlib.files().getSuslikAutoDownloadLimit()));
        }
      }
    };
    adapter.setItems(buildItems(), false);
    recyclerView.setAdapter(adapter);
    loadSize();
  }

  private List<ListItem> buildItems () {
    List<ListItem> items = new ArrayList<>();
    items.add(new ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL));
    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikStorageUsed, R.drawable.baseline_data_usage_24, SusStrings.get(SusStrings.STORAGE_USED), false));
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikStorageClear, R.drawable.baseline_delete_24, SusStrings.get(SusStrings.CLEAR_CACHE), false).setTextColorId(ColorId.textNegative));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.STORAGE_HINT), false));

    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikAutoDownload, R.drawable.baseline_file_download_24, SusStrings.get(SusStrings.AUTO_DOWNLOAD), false));
    if (tdlib.files().getSuslikAutoDownloadMode() != TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER) {
      items.add(new ListItem(ListItem.TYPE_SEPARATOR));
      items.add(new ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikAutoDownloadLimit, R.drawable.baseline_tune_24, SusStrings.get(SusStrings.AUTO_DL_LIMIT), false));
    }
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.AUTO_DL_HINT), false));
    return items;
  }

  private static String modeName (int mode) {
    switch (mode) {
      case TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_ALWAYS: return SusStrings.get(SusStrings.AUTO_DL_ALWAYS);
      case TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_WIFI: return SusStrings.get(SusStrings.AUTO_DL_WIFI);
      case TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER: return SusStrings.get(SusStrings.AUTO_DL_NEVER);
      default: return SusStrings.get(SusStrings.AUTO_DL_DEFAULT);
    }
  }

  private static String limitName (int limit) {
    if (limit == TdlibFilesManager.DOWNLOAD_LIMIT_NONE) {
      return SusStrings.get(SusStrings.NO_LIMIT);
    }
    return TdlibFilesManager.getDownloadLimitString(limit);
  }

  private void loadSize () {
    tdlib.client().send(new SusFunctions.Api("GET", "local:cache-size", null), r -> UI.post(() -> {
      if (isDestroyed() || !(r instanceof TdApi.Text)) return;
      try {
        long bytes = new JSONObject(((TdApi.Text) r).text).optLong("bytes");
        used = String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        adapter.updateValuedSettingById(R.id.btn_suslikStorageUsed);
      } catch (Exception ignored) { }
    }));
  }

  private void setAutoDownload (int mode, int limit) {
    boolean hadLimitRow = adapter.indexOfViewById(R.id.btn_suslikAutoDownloadLimit) != -1;
    tdlib.files().setSuslikAutoDownload(mode, limit);
    boolean needLimitRow = mode != TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER;
    if (hadLimitRow != needLimitRow) {
      adapter.setItems(buildItems(), false);
    } else {
      adapter.updateValuedSettingById(R.id.btn_suslikAutoDownload);
      adapter.updateValuedSettingById(R.id.btn_suslikAutoDownloadLimit);
    }
  }

  @Override
  public void onClick (View v) {
    int id = v.getId();
    if (id == R.id.btn_suslikStorageClear) {
      if (clearing) return;
      showOptions(SusStrings.get(SusStrings.STORAGE_CLEAR_CONFIRM), new int[] {R.id.btn_delete, R.id.btn_cancel},
        new String[] {SusStrings.get(SusStrings.CLEAR_CACHE), Lang.getString(R.string.Cancel)},
        new int[] {OptionColor.RED, OptionColor.NORMAL},
        new int[] {R.drawable.baseline_delete_24, R.drawable.baseline_cancel_24}, (itemView, optionId) -> {
          if (optionId == R.id.btn_delete) clear();
          return true;
        });
    } else if (id == R.id.btn_suslikAutoDownload) {
      int limit = tdlib.files().getSuslikAutoDownloadLimit();
      showOptions(new int[] {R.id.btn_suslikAutoDlAlways, R.id.btn_suslikAutoDlWifi, R.id.btn_suslikAutoDlNever},
        new String[] {SusStrings.get(SusStrings.AUTO_DL_ALWAYS), SusStrings.get(SusStrings.AUTO_DL_WIFI), SusStrings.get(SusStrings.AUTO_DL_NEVER)}, (itemView, optionId) -> {
          if (optionId == R.id.btn_suslikAutoDlAlways) {
            setAutoDownload(TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_ALWAYS, limit);
          } else if (optionId == R.id.btn_suslikAutoDlWifi) {
            setAutoDownload(TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_WIFI, limit);
          } else if (optionId == R.id.btn_suslikAutoDlNever) {
            setAutoDownload(TdlibFilesManager.SUSLIK_AUTO_DOWNLOAD_NEVER, limit);
          }
          return true;
        });
    } else if (id == R.id.btn_suslikAutoDownloadLimit) {
      String[] names = new String[LIMITS.length];
      for (int i = 0; i < LIMITS.length; i++) names[i] = limitName(LIMITS[i]);
      showOptions(LIMIT_IDS, names, (itemView, optionId) -> {
        for (int i = 0; i < LIMIT_IDS.length; i++) {
          if (LIMIT_IDS[i] == optionId) {
            setAutoDownload(tdlib.files().getSuslikAutoDownloadMode(), LIMITS[i]);
          }
        }
        return true;
      });
    }
  }

  private void clear () {
    clearing = true;
    tdlib.client().send(new SusFunctions.Api("POST", "local:clear-cache", null), r -> UI.post(() -> {
      clearing = false;
      if (isDestroyed()) return;
      if (r instanceof TdApi.Error) {
        UI.showToast(((TdApi.Error) r).message, Toast.LENGTH_LONG);
        return;
      }
      UI.showToast(SusStrings.get(SusStrings.CACHE_CLEARED), Toast.LENGTH_SHORT);
      used = "";
      adapter.updateValuedSettingById(R.id.btn_suslikStorageUsed);
      loadSize();
    }));
  }
}

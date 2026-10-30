/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.Context;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;

import androidx.recyclerview.widget.RecyclerView;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BuildConfig;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.ui.EditBaseController;
import org.thunderdog.challegram.ui.ListItem;
import org.thunderdog.challegram.ui.SettingsAdapter;
import org.thunderdog.challegram.widget.MaterialEditTextGroup;

import java.util.ArrayList;
import java.util.List;

import me.jagajaga.suslik.core.SusFunctions;
import me.vkryl.android.widget.FrameLayoutFix;

/**
 * Sign-in screen: server address, password and the authenticator (TOTP) code.
 * Replaces Telegram's phone-number login. Shown in authorizationStateWaitPhoneNumber.
 */
// feature: auth.sign_in
public class SusLoginController extends EditBaseController<Void> implements SettingsAdapter.TextChangeListener, View.OnClickListener {
  /** The server the sign-in screen suggests: the build's app.download_url (local.properties), without the trailing slash. */
  public static final String DEFAULT_SERVER = BuildConfig.DOWNLOAD_URL.replaceAll("/+$", "");

  public SusLoginController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  @Override
  public boolean isUnauthorized () {
    return true;
  }

  @Override
  public int getId () {
    return R.id.controller_suslikLogin;
  }

  @Override
  public CharSequence getName () {
    return SusStrings.get(SusStrings.LOGIN_TITLE);
  }

  /** Liquid glass (ui/glass): the fields as an inset card on the page's background; decided when the screen is built. */
  private final boolean glass = me.jagajaga.suslik.ui.glass.Glass.on();

  // Liquid glass: the bar in the glass bars' colours (the page's background, dark text and icons), as every other page.
  @Override
  protected int getHeaderColorId () {
    return glass ? org.thunderdog.challegram.theme.ColorId.background : super.getHeaderColorId();
  }

  @Override
  protected int getHeaderIconColorId () {
    return glass ? org.thunderdog.challegram.theme.ColorId.icon : super.getHeaderIconColorId();
  }

  @Override
  protected int getHeaderTextColorId () {
    return glass ? org.thunderdog.challegram.theme.ColorId.text : super.getHeaderTextColorId();
  }

  @Override
  protected int getRecyclerBackgroundColorId () {
    return glass ? org.thunderdog.challegram.theme.ColorId.background : org.thunderdog.challegram.theme.ColorId.filling;
  }

  private SettingsAdapter adapter;
  private ListItem server, username, password, code;

  @Override
  protected void onCreateView (Context context, FrameLayoutFix contentView, RecyclerView recyclerView) {
    adapter = new SettingsAdapter(this) {
      @Override
      protected void modifyEditText (ListItem item, ViewGroup parent, MaterialEditTextGroup editText) {
        if (glass) {
          // liquid: the fields are one rounded card (GlassCards) on the page's background
          org.thunderdog.challegram.support.ViewSupport.setThemedBackground(parent, org.thunderdog.challegram.theme.ColorId.filling, SusLoginController.this);
        }
        int id = item.getId();
        if (id == R.id.edit_suslikServer) {
          editText.getEditText().setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        } else if (id == R.id.edit_suslikUsername) {
          editText.getEditText().setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            editText.getEditText().setAutofillHints(View.AUTOFILL_HINT_USERNAME);
          }
        } else if (id == R.id.edit_suslikPassword) {
          editText.getEditText().setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            editText.getEditText().setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
          }
        } else if (id == R.id.edit_suslikCode) {
          editText.getEditText().setInputType(InputType.TYPE_CLASS_NUMBER);
        }
      }
    };
    adapter.setLockFocusOn(this, true);
    adapter.setTextChangeListener(this);

    List<ListItem> items = new ArrayList<>();
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.LOGIN_HINT), false));
    if (glass) items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(server = new ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikServer, 0, SusStrings.get(SusStrings.SERVER))
      .setStringValue(DEFAULT_SERVER));
    items.add(username = new ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikUsername, 0, SusStrings.get(SusStrings.USERNAME))
      .setStringValue(""));
    items.add(password = new ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikPassword, 0, SusStrings.get(SusStrings.PASSWORD))
      .setStringValue(""));
    items.add(code = new ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikCode, 0, SusStrings.get(SusStrings.CODE))
      .setStringValue("")
      .setInputFilters(new InputFilter[] {new InputFilter.LengthFilter(8)})
      .setOnEditorActionListener(new SimpleEditorActionListener(EditorInfo.IME_ACTION_DONE, this)));
    if (glass) items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    items.add(new ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, SusStrings.get(SusStrings.LOGIN_FOOTER), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_TOP));
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikPasskey, R.drawable.baseline_vpn_key_24, SusStrings.get(SusStrings.PASSKEY), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    adapter.setItems(items, false);
    recyclerView.setOverScrollMode(View.OVER_SCROLL_NEVER);
    recyclerView.setAdapter(adapter);
    if (glass) me.jagajaga.suslik.ui.glass.GlassCards.attach(recyclerView);
    setDoneIcon(R.drawable.baseline_arrow_forward_24);
    updateDoneState();
  }

  /**
   * suslik://demo-sign-in (the CI emulator captures): signs in to the built-in offline demo without typing, since adb
   * text input on the emulator drops and reorders characters. Only acts on this screen; the demo has no data or
   * network access, so nothing is reachable through it that typing "demo" would not reach.
   */
  public void signInDemo () {
    if (isDestroyed() || isDoneInProgress()) return;
    server.setStringValue(me.jagajaga.suslik.core.FakeBackend.DEMO_URL);
    username.setStringValue("demo");
    password.setStringValue(me.jagajaga.suslik.core.FakeBackend.DEMO_PASSWORD);
    code.setStringValue("123456");
    onDoneClick();
  }

  private boolean isGoodInput () {
    return !server.getStringValue().trim().isEmpty() && !password.getStringValue().isEmpty();
  }

  private void updateDoneState () {
    setDoneVisible(isGoodInput());
  }

  @Override
  public void onTextChanged (int id, ListItem item, MaterialEditTextGroup v) {
    String text = v.getText().toString();
    if (id == R.id.edit_suslikServer) {
      server.setStringValue(text);
    } else if (id == R.id.edit_suslikUsername) {
      username.setStringValue(text);
    } else if (id == R.id.edit_suslikPassword) {
      password.setStringValue(text);
    } else if (id == R.id.edit_suslikCode) {
      code.setStringValue(text);
    }
    updateDoneState();
  }

  @Override
  protected boolean onDoneClick () {
    if (!isGoodInput() || isDoneInProgress()) {
      return true;
    }
    setDoneInProgress(true);
    String device = Build.MANUFACTURER + " " + Build.MODEL;
    tdlib.client().send(new SusFunctions.Login(server.getStringValue(), username.getStringValue().trim(), password.getStringValue(), code.getStringValue(), device), result -> {
      tdlib.ui().post(() -> {
        if (isDestroyed()) {
          return;
        }
        setDoneInProgress(false);
        if (result.getConstructor() == TdApi.Error.CONSTRUCTOR) {
          TdApi.Error error = (TdApi.Error) result;
          UI.showToast(error.message, android.widget.Toast.LENGTH_LONG);
        } else {
          hideSoftwareKeyboard();
        }
      });
    });
    return true;
  }

  @Override
  public void onClick (View v) {
    if (v.getId() == R.id.btn_suslikPasskey && !isDoneInProgress()) {
      String url = server.getStringValue().trim();
      if (url.isEmpty()) return;
      setDoneInProgress(true);
      SusPasskeys.signIn(this, url, ok -> {
        if (!isDestroyed()) setDoneInProgress(false);
      });
    }
  }
}

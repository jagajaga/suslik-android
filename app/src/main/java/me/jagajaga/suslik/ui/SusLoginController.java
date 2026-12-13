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
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.ui.EditBaseController;
import org.thunderdog.challegram.ui.ListItem;
import org.thunderdog.challegram.ui.SettingsAdapter;
import org.thunderdog.challegram.widget.MaterialEditTextGroup;

import java.util.ArrayList;
import java.util.List;

import me.jagajaga.suslik.core.PendingPair;
import me.jagajaga.suslik.core.SusEngine;
import me.jagajaga.suslik.core.SusFunctions;
import me.jagajaga.suslik.core.SusPair;
import me.jagajaga.suslik.core.SusPairLink;
import me.vkryl.android.widget.FrameLayoutFix;

/**
 * Sign-in screen: server address, password and the authenticator (TOTP) code.
 * Replaces Telegram's phone-number login. Shown in authorizationStateWaitPhoneNumber.
 */
// feature: auth.sign_in, auth.passkey_sign_in
public class SusLoginController extends EditBaseController<Void> implements SettingsAdapter.TextChangeListener, View.OnClickListener {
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
      .setStringValue("")); // no built-in server: a fresh install asks for one (a signed-in app keeps its own session)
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
    items.add(new ListItem(ListItem.TYPE_SEPARATOR));
    // "Try the demo": the built-in offline demo, no account needed (as the Mac's and iPhone's sign-in). Settings'
    // "Leave the demo" comes back here.
    items.add(new ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikTryDemo, R.drawable.baseline_explore_24, SusStrings.get(SusStrings.TRY_DEMO), false));
    items.add(new ListItem(ListItem.TYPE_SHADOW_BOTTOM));
    adapter.setItems(items, false);
    recyclerView.setOverScrollMode(View.OVER_SCROLL_NEVER);
    recyclerView.setAdapter(adapter);
    if (glass) me.jagajaga.suslik.ui.glass.GlassCards.attach(recyclerView);
    setDoneIcon(R.drawable.baseline_arrow_forward_24);
    updateDoneState();
    // a setup link opened from another app while this screen did not exist yet
    SusPairLink pending = PendingPair.take();
    if (pending != null) pairFromLink(pending, SusPairLink.Source.OPENED);
  }

  /**
   * "Try the demo" and suslik://demo-sign-in (the CI emulator captures, since adb text input on the emulator drops and
   * reorders characters): signs in to the built-in offline demo without typing, straight to the chat list. Only acts on
   * this screen; the demo has no data or network access, so nothing is reachable through it that typing "demo" would
   * not reach.
   */
  public void signInDemo () {
    if (isDestroyed() || isDoneInProgress()) return;
    server.setStringValue(me.jagajaga.suslik.core.FakeBackend.DEMO_URL);
    username.setStringValue("demo");
    password.setStringValue(me.jagajaga.suslik.core.FakeBackend.DEMO_PASSWORD);
    code.setStringValue("123456");
    // CI's captures and launch gate come to the chat list: no setup step over it (typing "demo" still offers it).
    me.jagajaga.suslik.connect.SusSetup.setQuietSignIn(true);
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
      SusPairLink link = SusPairLink.parse(text);
      if (link != null) {
        // a pasted setup link: the field never holds it, the phone connects instead
        server.setStringValue("");
        v.setText("");
        updateDoneState();
        pairFromLink(link, SusPairLink.Source.PASTED);
        return;
      }
      if (SusPairLink.looksLikePairLink(text)) {
        server.setStringValue("");
        v.setText("");
        updateDoneState();
        showPairError(SusStrings.get(SusStrings.BAD_SETUP_LINK));
        return;
      }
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
          me.jagajaga.suslik.connect.SusSetup.setQuietSignIn(false);
          UI.showToast(me.jagajaga.suslik.core.PlainReason.of(error, null), android.widget.Toast.LENGTH_LONG);
        } else {
          hideSoftwareKeyboard();
          me.jagajaga.suslik.connect.SusSetup.signedIn(context()); // the optional "Connect your sources" step comes next
        }
      });
    });
    return true;
  }

  private ListItem pairError;

  private void clearPairError () {
    if (pairError != null) {
      adapter.removeItem(pairError);
      pairError = null;
    }
  }

  private void showPairError (String text) {
    clearPairError();
    // right under the hint, above the fields
    pairError = new ListItem(ListItem.TYPE_DESCRIPTION, R.id.text_suslikPairError, 0, text, false)
      .setTextColorId(org.thunderdog.challegram.theme.ColorId.textNegative);
    adapter.addItem(1, pairError);
  }

  /** Connects this phone with a setup link; a link opened from another app is confirmed first. */
  // feature: auth.pair
  public void pairFromLink (SusPairLink link, SusPairLink.Source source) {
    if (isDestroyed() || isDoneInProgress()) return;
    if (!source.needsConfirmation()) {
      pair(link);
      return;
    }
    showConfirm(SusStrings.get(SusStrings.PAIR_CONFIRM).replace("%s", link.host()), SusStrings.get(SusStrings.PAIR_CONNECT),
      R.drawable.baseline_arrow_forward_24, ViewController.OptionColor.BLUE, () -> pair(link));
  }

  /** The host of the server this app is signed in to, or null when it is not signed in. */
  // feature: auth.pair
  public static String signedInHost () {
    return hostOf(SusEngine.sessionServer());
  }

  /** The host[:port] of a gateway URL, or the text itself when it has none; null for null. */
  public static String hostOf (String current) {
    if (current == null) return null;
    String authority = android.net.Uri.parse(current).getAuthority();
    return authority != null ? authority : current;
  }

  // feature: auth.pair
  private void pair (SusPairLink link) {
    if (isDestroyed() || isDoneInProgress()) return;
    clearPairError();
    setDoneInProgress(true);
    String device = Build.MANUFACTURER + " " + Build.MODEL;
    tdlib.client().send(new SusFunctions.Pair(link.server, link.code, device), result -> {
      tdlib.ui().post(() -> {
        if (isDestroyed()) return;
        setDoneInProgress(false);
        if (result.getConstructor() == TdApi.Error.CONSTRUCTOR) {
          TdApi.Error error = (TdApi.Error) result;
          String host = link.host();
          if (SusPair.failureOf(error) == SusPair.Failure.SIGNED_IN) {
            String current = signedInHost();
            if (current != null) host = current;
          }
          showPairError(SusPairMessagesKt.pairErrorText(error, host));
        } else {
          hideSoftwareKeyboard();
          // The optional "Connect your sources" step comes next (not in CI's setup-link checks, which expect the chat list).
          if (!me.jagajaga.suslik.settings.SusDemo.INSTANCE.pairChecks(context())) me.jagajaga.suslik.connect.SusSetup.signedIn(context());
        }
      });
    });
  }

  @Override
  public void onClick (View v) {
    if (v.getId() == R.id.btn_suslikTryDemo) {
      hideSoftwareKeyboard();
      signInDemo();
      return;
    }
    if (v.getId() == R.id.btn_suslikPasskey && !isDoneInProgress()) {
      String url = server.getStringValue().trim();
      if (url.isEmpty()) return;
      setDoneInProgress(true);
      SusPasskeys.signIn(this, url, ok -> {
        if (ok) me.jagajaga.suslik.connect.SusSetup.signedIn(context());
        if (!isDestroyed()) setDoneInProgress(false);
      });
    }
  }
}

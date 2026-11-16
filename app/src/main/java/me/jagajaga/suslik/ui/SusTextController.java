/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.data.TD;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Screen;

/**
 * "Select text": a message's text, formatted, in a plain Android text view, so any fragment can
 * be selected with the system handles and copied or shared from the selection toolbar.
 */
// feature: chat.selection.document
public class SusTextController extends ViewController<TdApi.FormattedText> {
  public SusTextController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  public static void open (ViewController<?> from, TdApi.FormattedText text) {
    if (text == null || text.text == null || text.text.isEmpty()) return;
    SusTextController c = new SusTextController(from.context(), from.tdlib());
    c.setArguments(text);
    from.navigateTo(c);
  }

  @Override
  public int getId () {
    return R.id.controller_suslikText;
  }

  @Override
  public CharSequence getName () {
    return SusStrings.get(SusStrings.SELECT_TEXT);
  }

  @Override
  protected View onCreateView (Context context) {
    TextView text = new TextView(context);
    text.setText(TD.toDisplayCharSequence(getArgumentsStrict()));
    text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f);
    text.setLineSpacing(Screen.dp(3f), 1f);
    text.setTextColor(Theme.textAccentColor());
    text.setLinkTextColor(Theme.getColor(org.thunderdog.challegram.theme.ColorId.textLink));
    text.setHighlightColor(Theme.getColor(org.thunderdog.challegram.theme.ColorId.textSelectionHighlight));
    text.setPadding(Screen.dp(18f), Screen.dp(16f), Screen.dp(18f), Screen.dp(32f));
    // Selectable text with the standard handles and Copy / Share / Select all toolbar.
    text.setTextIsSelectable(true);
    ScrollView scroll = new ScrollView(context);
    scroll.setBackgroundColor(Theme.fillingColor());
    scroll.setFillViewport(true);
    scroll.addView(text);
    setSuslikScrollUnder(scroll, scroll); // liquid: the text scrolls under the frosted bar
    return scroll;
  }
}

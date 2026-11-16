/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;

import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONObject;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;

import me.jagajaga.suslik.core.SusFunctions;

/** A Markdown table from a message, drawn as a real table: header, borders, alignment, scrolling. */
// feature: chat.tables
public class SusTableController extends ViewController<String> {
  public SusTableController (Context context, Tdlib tdlib) {
    super(context, tdlib);
  }

  /** Loads the tables of a message and opens them. */
  public static void open (ViewController<?> from, long chatId, long messageId) {
    from.tdlib().client().send(new SusFunctions.GetMessageTables(chatId, messageId), r -> UI.post(() -> {
      if (from.isDestroyed() || !(r instanceof TdApi.Text)) return;
      SusTableController c = new SusTableController(from.context(), from.tdlib());
      c.setArguments(((TdApi.Text) r).text);
      from.navigateTo(c);
    }));
  }

  @Override
  public int getId () {
    return R.id.controller_suslikTable;
  }

  @Override
  public CharSequence getName () {
    return SusStrings.get(SusStrings.TABLE);
  }

  private TextView cell (Context context, String text, boolean header, int align) {
    TextView v = new TextView(context);
    v.setText(text);
    v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
    v.setTextColor(Theme.textAccentColor());
    v.setTypeface(header ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    v.setMaxWidth(Screen.dp(260f));
    v.setPadding(Screen.dp(12f), Screen.dp(10f), Screen.dp(12f), Screen.dp(10f));
    v.setGravity((align == 3 ? Gravity.END : align == 2 ? Gravity.CENTER_HORIZONTAL : Gravity.START) | Gravity.CENTER_VERTICAL);
    v.setEllipsize(null);
    GradientDrawable border = new GradientDrawable();
    border.setColor(header ? Theme.backgroundColor() : Theme.fillingColor());
    border.setStroke(Math.max(1, Screen.dp(.5f)), Theme.separatorColor());
    v.setBackground(border);
    return v;
  }

  @Override
  protected View onCreateView (Context context) {
    LinearLayout column = new LinearLayout(context);
    column.setOrientation(LinearLayout.VERTICAL);
    column.setPadding(Screen.dp(12f), Screen.dp(12f), Screen.dp(12f), Screen.dp(24f));
    try {
      JSONArray tables = new JSONObject(getArgumentsStrict()).getJSONArray("tables");
      for (int t = 0; t < tables.length(); t++) {
        JSONObject table = tables.getJSONObject(t);
        JSONArray header = table.getJSONArray("header");
        JSONArray rows = table.getJSONArray("rows");
        JSONArray align = table.optJSONArray("alignments");
        TableLayout layout = new TableLayout(context);
        TableRow head = new TableRow(context);
        for (int i = 0; i < header.length(); i++) {
          head.addView(cell(context, header.getString(i), true, align != null ? align.optInt(i) : 0));
        }
        layout.addView(head);
        for (int r = 0; r < rows.length(); r++) {
          JSONArray row = rows.getJSONArray(r);
          TableRow tr = new TableRow(context);
          for (int i = 0; i < Math.max(row.length(), header.length()); i++) {
            tr.addView(cell(context, i < row.length() ? row.getString(i) : "", false, align != null ? align.optInt(i) : 0));
          }
          layout.addView(tr);
        }
        HorizontalScrollView h = new HorizontalScrollView(context);
        h.addView(layout);
        me.jagajaga.suslik.ui.glass.GlassCards.asCard(h); // liquid: each table is a rounded card
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (t > 0) lp.topMargin = Screen.dp(20f);
        column.addView(h, lp);
      }
    } catch (Exception e) {
      TextView error = new TextView(context);
      error.setText(TextUtils.isEmpty(e.getMessage()) ? "—" : e.getMessage());
      column.addView(error);
    }
    ScrollView scroll = new ScrollView(context);
    scroll.setBackgroundColor(Theme.backgroundColor());
    scroll.addView(column);
    setSuslikScrollUnder(scroll, scroll); // liquid: the tables scroll under the frosted bar
    return scroll;
  }
}

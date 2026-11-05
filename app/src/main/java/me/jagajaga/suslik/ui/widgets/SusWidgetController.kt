/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.widgets

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import me.jagajaga.suslik.core.Widget
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId

/** A widget full screen: Telegram X's header with the title and Back, and the page ([SusWidgetHost] moves it here). */
class SusWidgetController(context: Context, tdlib: Tdlib) : ViewController<SusWidgetController.Args>(context, tdlib) {
  class Args(val widget: Widget, val message: TGMessage)

  override fun getId(): Int = R.id.controller_suslikWidget
  override fun getName(): CharSequence = argumentsStrict.widget.title
  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK

  override fun onCreateView(context: Context): View {
    val frame = FrameLayout(context)
    frame.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    ViewSupport.setThemedBackground(frame, ColorId.background, this)
    SusWidgetHost.enterFull(frame, argumentsStrict.message, argumentsStrict.widget)
    return frame
  }

  override fun destroy() {
    SusWidgetHost.leaveFull()
    super.destroy()
  }
}

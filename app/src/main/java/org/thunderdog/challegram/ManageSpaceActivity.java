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
 * File created on 17/07/2017
 */
package org.thunderdog.challegram;

import android.os.Bundle;

import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibManager;
import me.jagajaga.suslik.settings.SusStorageController;

public class ManageSpaceActivity extends BaseActivity {
  @Override
  protected boolean needDrawer () {
    return false;
  }

  @Override
  public void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    // Android's "Manage space" button: Suslik's own storage page. The account is set first, as MainActivity does:
    // BaseActivity's resume reads it.
    Tdlib tdlib = TdlibManager.instance().current();
    setTdlib(tdlib);
    navigation.initController(new SusStorageController(this, tdlib));
  }
}

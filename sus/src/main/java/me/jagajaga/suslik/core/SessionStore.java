/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/**
 * The signed-in session of one account, kept next to the account's (app-private) database
 * directory. Holds the per-device token, never the password or TOTP secret.
 */
final class SessionStore {
  private static final String FILE_NAME = "suslik-session.properties";
  private final File file;

  SessionStore (File databaseDirectory) {
    this.file = new File(databaseDirectory, FILE_NAME);
  }

  SusModel.Session load () {
    if (!file.isFile()) {
      return null;
    }
    Properties props = new Properties();
    try (InputStream in = new FileInputStream(file)) {
      props.load(in);
    } catch (IOException e) {
      return null;
    }
    String url = props.getProperty("serverUrl", "");
    String token = props.getProperty("token", "");
    if (url.isEmpty() || token.isEmpty()) {
      return null;
    }
    SusModel.Session s = new SusModel.Session(url, token, props.getProperty("ownerName", "Me"), props.getProperty("botName", ""));
    s.account = props.getProperty("account", "");
    s.owner = props.getProperty("owner", "");
    s.ownerLabel = props.getProperty("ownerLabel", "");
    return s;
  }

  void save (SusModel.Session s) {
    File dir = file.getParentFile();
    if (dir != null && !dir.exists() && !dir.mkdirs()) {
      SusEngine.log("cannot create %s", dir);
    }
    Properties props = new Properties();
    props.setProperty("serverUrl", s.serverUrl);
    props.setProperty("token", s.token);
    props.setProperty("ownerName", s.ownerName == null ? "" : s.ownerName);
    props.setProperty("botName", s.botName == null ? "" : s.botName);
    if (s.account != null && !s.account.isEmpty()) props.setProperty("account", s.account);
    if (s.owner != null && !s.owner.isEmpty()) props.setProperty("owner", s.owner);
    if (s.ownerLabel != null && !s.ownerLabel.isEmpty()) props.setProperty("ownerLabel", s.ownerLabel);
    File tmp = new File(file.getPath() + ".tmp");
    try (OutputStream out = new FileOutputStream(tmp)) {
      props.store(out, "Suslik session");
    } catch (IOException e) {
      SusEngine.log("cannot save session: %s", e.getMessage());
      return;
    }
    if (!tmp.renameTo(file)) {
      SusEngine.log("cannot move session file into place");
    }
  }

  void clear () {
    if (file.exists() && !file.delete()) {
      SusEngine.log("cannot delete session file");
    }
  }
}

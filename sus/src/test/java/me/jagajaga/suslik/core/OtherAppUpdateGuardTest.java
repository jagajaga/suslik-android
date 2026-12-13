package me.jagajaga.suslik.core;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Suslik and Suslik Exp (the experimental branch's app, its own application id) are installed side by side: the
 * self-update installs a downloaded APK only when it is this very app's, so a server serving the other app's feed can
 * never install or update the other app from this one (the owner's everyday Suslik from Suslik Exp).
 */
public class OtherAppUpdateGuardTest {
  private static String read (String path) throws Exception {
    File f = new File(UpdatesWordsTest.root(), path);
    assertTrue("moved? " + path, f.isFile());
    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
  }

  @Test public void theDownloadedApkMustBeThisApps () throws Exception {
    String u = read("app/src/main/java/me/jagajaga/suslik/ui/SusUpdater.java");
    int check = u.indexOf("otherApp(context, target)");
    int ready = u.indexOf("setState(READY)");
    assertTrue("runDownload checks the APK's package", check > 0);
    assertTrue("before the APK is offered for install", check < ready && u.indexOf("apk = target;") > check);
    String fn = u.substring(u.indexOf("static String otherApp ("));
    fn = fn.substring(0, fn.indexOf("\n  }\n"));
    assertTrue(fn.contains("getPackageArchiveInfo(apk.getPath(), 0)"));
    assertTrue("compared with this app's own package", fn.contains("context.getPackageName().equals(pkg)"));
    // an unreadable APK is refused too, never waved through
    assertTrue(fn.contains("if (pkg == null) return \""));
    String after = u.substring(check, ready);
    assertTrue("the other app's APK is deleted and the download fails", after.contains("target.delete()") && after.contains("throw new IOException(other)"));
  }
}

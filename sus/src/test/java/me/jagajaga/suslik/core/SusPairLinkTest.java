package me.jagajaga.suslik.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class SusPairLinkTest {
  private static final String LINK = "suslik://pair?server=https%3A%2F%2F203-0-113-7.sslip.io&code=AB2C3D4E";

  @Test public void parsesTheContractLink () {
    SusPairLink l = SusPairLink.parse(LINK);
    assertEquals("https://203-0-113-7.sslip.io", l.server);
    assertEquals("AB2C3D4E", l.code);
    assertEquals("203-0-113-7.sslip.io", l.host());
    assertEquals(LINK, l.toUri());
  }

  @Test public void acceptsPastedVariants () {
    assertEquals("AB2C3D4E", SusPairLink.parse("  " + LINK + "\n").code);
    assertEquals("AB2C3D4E", SusPairLink.parse("Open this: " + LINK + " to connect").code);
    assertEquals("AB2C3D4E", SusPairLink.parse("SUSLIK://PAIR?code=ab2c-3d4e&server=https%3A%2F%2F203-0-113-7.sslip.io").code);
    assertEquals("https://s.example.com:8443", SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fs.example.com%3A8443%2F&code=AB2C3D4E").server);
    assertEquals("https://s.example.com", SusPairLink.parse("suslik://pair?server=https://s.example.com&code=AB2C3D4E").server);
    assertEquals("demo", SusPairLink.parse("suslik://pair?server=demo&code=DEMA2345").server);
  }

  @Test public void parsesTheLandingLink () {
    SusPairLink l = SusPairLink.parse("https://203-0-113-7.sslip.io/pair?code=ab2c-3d4e");
    assertEquals("https://203-0-113-7.sslip.io", l.server);
    assertEquals("AB2C3D4E", l.code);
    assertEquals(LINK, l.toUri());
    assertEquals("AB2C3D4E", SusPairLink.parse("HTTPS://s.example.com:8443/pair?utm=x&code=AB2C3D4E&y=1").code);
    assertNull(SusPairLink.parse("http://203-0-113-7.sslip.io/pair?code=AB2C3D4E"));    // not https
    assertNull(SusPairLink.parse("https://203-0-113-7.sslip.io/chats?code=AB2C3D4E"));  // not /pair
  }

  @Test public void rejectsBrokenLinks () {
    assertNull(SusPairLink.parse("suslik://pair?server=http%3A%2F%2Fs.example.com&code=AB2C3D4E"));      // not https
    assertNull(SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fu%3Ap%40s.example.com&code=AB2C3D4E")); // userinfo
    assertNull(SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fs.example.com%3Fx%3D1&code=AB2C3D4E")); // query
    assertNull(SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fs.example.com&code=AB2C3D4"));       // 7 chars
    assertNull(SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fs.example.com&code=AB1C3D4E"));      // '1' not allowed
    assertNull(SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fs.example.com&code=AB2C3D4O"));      // nor I, L, O
    assertNull(SusPairLink.parse("suslik://pair?code=AB2C3D4E"));
    assertNull(SusPairLink.parse("suslik://chats"));
    assertTrue(SusPairLink.looksLikePairLink("suslik://pair?code=AB2C3D4E"));
    assertTrue(SusPairLink.looksLikePairLink("see https://s.example.com/pair?code=zz"));
    assertFalse(SusPairLink.looksLikePairLink("https://s.example.com/chats?code=AB2C3D4E"));
    assertFalse(SusPairLink.looksLikePairLink("suslik://chats"));
    assertNull(SusLink.parse(LINK)); // no clash with the in-app links
    assertNull(SusLink.parse("https://s.example.com/pair?code=AB2C3D4E"));
  }

  @Test public void toleratesWrappingFromMessengers () {
    assertEquals("AB2C3D4E", SusPairLink.parse(LINK + ".").code);
    assertEquals("AB2C3D4E", SusPairLink.parse("(" + LINK + ")").code);
    assertEquals("AB2C3D4E", SusPairLink.parse("\"" + LINK + "\",").code);
    assertEquals("https://h.example.com", SusPairLink.parse("<https://h.example.com/pair?code=AB2C3D4E>").server);
    assertEquals("AB2C3D4E", SusPairLink.parse("[x](https://h.example.com/pair?code=AB2C3D4E)!").code);
  }

  @Test public void malformedEncodingIsNull () {
    assertNull(SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fs.example.com&code=AB2C3D4E%ZZ"));
    assertNull(SusPairLink.parse("suslik://pair?server=%ZZ&code=AB2C3D4E"));
  }

  @Test public void neverPrintsTheCode () {
    assertFalse(SusPairLink.parse(LINK).toString().contains("AB2C3D4E"));
  }

  @Test public void onlyOpenedLinksAskFirst () {
    assertTrue(SusPairLink.Source.OPENED.needsConfirmation());
    assertFalse(SusPairLink.Source.PASTED.needsConfirmation());
  }

  @Test public void hostIsTheAuthorityWithoutThePath () {
    SusPairLink l = SusPairLink.parse("suslik://pair?server=https%3A%2F%2Fh.example%3A8443%2Fsuslik&code=K7M2QX9P");
    assertEquals("https://h.example:8443/suslik", l.server);
    assertEquals("h.example:8443", l.host());
    assertEquals("demo", SusPairLink.parse("suslik://pair?server=demo&code=K7M2QX9P").host());
  }

  @Test public void hostCaseFoldingIgnoresTheDefaultLocale () {
    java.util.Locale saved = java.util.Locale.getDefault();
    try {
      java.util.Locale.setDefault(new java.util.Locale("tr", "TR"));
      SusPairLink p = SusPairLink.parse("https://INFO.Example.com/pair?code=AB2C3D4E");
      assertEquals("https://info.example.com", p.server);
    } finally {
      java.util.Locale.setDefault(saved);
    }
  }
}

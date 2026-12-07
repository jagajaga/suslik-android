/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * The payment card form (Settings → Secrets & payments → Card): what is typed is checked here before it is sent,
 * as the host checks it again (the server's selfadmin/payments.py validate_card). Nothing here keeps or logs a value.
 */
public final class CardCheck {
  private CardCheck () { }

  public static String digits (String s) {
    StringBuilder b = new StringBuilder();
    if (s != null) for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= '0' && s.charAt(i) <= '9') b.append(s.charAt(i));
    return b.toString();
  }

  public static boolean luhn (String digits) {
    int sum = 0;
    boolean twice = false;
    for (int i = digits.length() - 1; i >= 0; i--) {
      int d = digits.charAt(i) - '0';
      if (twice) { d *= 2; if (d > 9) d -= 9; }
      sum += d;
      twice = !twice;
    }
    return digits.length() > 0 && sum % 10 == 0;
  }

  /** Visa, Mastercard, Amex, Discover, or "" while it cannot be told. */
  public static String brand (String raw) {
    String d = digits(raw);
    if (d.startsWith("4")) return "Visa";
    if (d.length() >= 2) {
      int two = Integer.parseInt(d.substring(0, 2));
      if (two >= 51 && two <= 55) return "Mastercard";
      if (two == 34 || two == 37) return "Amex";
      if (two == 65) return "Discover";
    }
    if (d.length() >= 4) {
      int four = Integer.parseInt(d.substring(0, 4));
      if (four >= 2221 && four <= 2720) return "Mastercard";
      if (four == 6011 || (four >= 6440 && four <= 6499)) return "Discover";
    }
    return "";
  }

  /** "4242424242424242" → "4242 4242 4242 4242" (Amex 4-6-5), at most 19 digits. */
  public static String format (String raw) {
    String d = digits(raw);
    if (d.length() > 19) d = d.substring(0, 19);
    int[] groups = "Amex".equals(brand(d)) ? new int[] {4, 6, 5} : new int[] {4, 4, 4, 4, 3};
    StringBuilder b = new StringBuilder();
    int at = 0;
    for (int g : groups) {
      if (at >= d.length()) break;
      if (b.length() > 0) b.append(' ');
      b.append(d, at, Math.min(d.length(), at + g));
      at += g;
    }
    return b.toString();
  }

  public static boolean numberOk (String raw) {
    String d = digits(raw);
    return d.length() >= 12 && d.length() <= 19 && luhn(d);
  }

  /** "1230" or "12/30" → "12/30"; what is typed so far otherwise. */
  public static String formatExp (String raw) {
    String d = digits(raw);
    if (d.length() > 4) d = d.substring(0, 4);
    return d.length() <= 2 ? d : d.substring(0, 2) + "/" + d.substring(2);
  }

  /** MM/YY, this month or later (and not more than 20 years away). */
  public static boolean expOk (String exp, int year, int month) {
    String d = digits(exp);
    if (d.length() != 4) return false;
    int mm = Integer.parseInt(d.substring(0, 2)), yy = 2000 + Integer.parseInt(d.substring(2));
    if (mm < 1 || mm > 12) return false;
    int at = yy * 12 + mm, now = year * 12 + month;
    return at >= now && at <= now + 20 * 12;
  }

  public static boolean cvcOk (String cvc, String number) {
    String d = digits(cvc);
    if (d.length() != (cvc == null ? 0 : cvc.trim().length())) return false;
    return "Amex".equals(brand(number)) ? d.length() == 4 : d.length() == 3;
  }

  /** The first field that is wrong ("number", "exp", "cvc"), or null when the card can be sent. */
  public static String problem (String number, String exp, String cvc, int year, int month) {
    if (!numberOk(number)) return "number";
    if (!expOk(exp, year, month)) return "exp";
    if (!cvcOk(cvc, number)) return "cvc";
    return null;
  }

  /** "€200" from "200.00" and "EUR"; amounts as the host keeps them (two decimals). */
  public static String money (String amount, String currency) {
    String a = amount == null ? "" : amount;
    if (a.endsWith(".00")) a = a.substring(0, a.length() - 3);
    String sign = "EUR".equals(currency) ? "€" : "USD".equals(currency) ? "$" : "GBP".equals(currency) ? "£" : "";
    return sign.isEmpty() ? a + " " + currency : sign + a;
  }
}

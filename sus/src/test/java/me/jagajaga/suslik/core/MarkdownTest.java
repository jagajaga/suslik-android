package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MarkdownTest {
  private static TdApi.TextEntity only (TdApi.FormattedText t, Class<? extends TdApi.TextEntityType> type) {
    TdApi.TextEntity found = null;
    for (TdApi.TextEntity e : t.entities) {
      if (type.isInstance(e.type)) {
        assertTrue("more than one " + type.getSimpleName(), found == null);
        found = e;
      }
    }
    assertTrue("no " + type.getSimpleName(), found != null);
    return found;
  }

  private static String slice (TdApi.FormattedText t, TdApi.TextEntity e) {
    return t.text.substring(e.offset, e.offset + e.length);
  }

  @Test
  public void inlineSpans () {
    TdApi.FormattedText t = Markdown.parse("Say **hi** to *you* and `code` ~~old~~");
    assertEquals("Say hi to you and code old", t.text);
    assertEquals("hi", slice(t, only(t, TdApi.TextEntityTypeBold.class)));
    assertEquals("you", slice(t, only(t, TdApi.TextEntityTypeItalic.class)));
    assertEquals("code", slice(t, only(t, TdApi.TextEntityTypeCode.class)));
    assertEquals("old", slice(t, only(t, TdApi.TextEntityTypeStrikethrough.class)));
  }

  @Test
  public void snakeCaseIsNotItalic () {
    TdApi.FormattedText t = Markdown.parse("call some_function_name now");
    assertEquals("call some_function_name now", t.text);
    assertEquals(0, t.entities.length);
  }

  @Test
  public void linksAndHeadingsAndLists () {
    TdApi.FormattedText t = Markdown.parse("# Title\n\n- one\n- [site](https://example.com)\n\nsee https://example.org");
    assertEquals("Title\n\n• one\n• site\n\nsee https://example.org", t.text);
    assertEquals("Title", slice(t, only(t, TdApi.TextEntityTypeBold.class)));
    TdApi.TextEntity link = only(t, TdApi.TextEntityTypeTextUrl.class);
    assertEquals("site", slice(t, link));
    assertEquals("https://example.com", ((TdApi.TextEntityTypeTextUrl) link.type).url);
    assertEquals("https://example.org", slice(t, only(t, TdApi.TextEntityTypeUrl.class)));
  }

  @Test
  public void codeBlocksAndTables () {
    TdApi.FormattedText t = Markdown.parse("Run:\n```bash\nls -la *.md\n```\n| a | b |\n|---|---|\n| 1 | 2 |");
    assertEquals("Run:\n\nls -la *.md\n\na  b\n─  ─\n1  2", t.text);
    TdApi.TextEntity code = only(t, TdApi.TextEntityTypePreCode.class);
    assertEquals("ls -la *.md", slice(t, code));
    assertEquals("bash", ((TdApi.TextEntityTypePreCode) code.type).language);
    assertEquals("a  b\n─  ─\n1  2", slice(t, only(t, TdApi.TextEntityTypePre.class)));
  }

  @Test
  public void emojiOffsetsAreUtf16 () {
    TdApi.FormattedText t = Markdown.parse("😀 **жирный**");
    assertEquals("😀 жирный", t.text);
    TdApi.TextEntity b = only(t, TdApi.TextEntityTypeBold.class);
    assertEquals(3, b.offset);
    assertEquals("жирный", slice(t, b));
  }

  @Test
  public void quotes () {
    TdApi.FormattedText t = Markdown.parse("> quoted **line**\n> second\n\nafter");
    assertEquals("quoted line\nsecond\nafter", t.text);
    assertEquals("quoted line\nsecond", slice(t, only(t, TdApi.TextEntityTypeBlockQuote.class)));
  }

  @Test
  public void tablesAsJsonForTheTableView () throws Exception {
    String json = SusEngine.tablesJson("Итоги:\n\n| Город | Дни |\n|:---|---:|\n| Лиссабон | 3 |\n| Порту | 2 |\n");
    org.json.JSONObject t = new org.json.JSONObject(json).getJSONArray("tables").getJSONObject(0);
    org.junit.Assert.assertEquals("Город", t.getJSONArray("header").getString(0));
    org.junit.Assert.assertEquals("Порту", t.getJSONArray("rows").getJSONArray(1).getString(0));
    org.junit.Assert.assertEquals(Markdown.ALIGN_RIGHT, t.getJSONArray("alignments").getInt(1));
    org.junit.Assert.assertEquals("{\"tables\":[]}", SusEngine.tablesJson("no tables"));
  }
}

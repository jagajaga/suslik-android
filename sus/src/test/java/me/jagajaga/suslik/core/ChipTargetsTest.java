/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Every chip is a 48 dp target, in every row of chips that wrap (the asks card's Send / Edit / Deny over More), not
 * only the last: laid out as ui/SusChipsView lays them, in dp, rows {@link ChipTargets#ROW_GAP} apart.
 */
// feature: asks.list
public class ChipTargetsTest {
  static final float TOP = 4f;

  /** [rows] rows of chips [widths] wide each, from 16 dp, the view [height] dp tall as SusChipsView measures it. */
  static float[][] lay (int rows, float... widths) {
    List<float[]> out = new ArrayList<>();
    for (int row = 0; row < rows; row++) {
      float x = 16f, top = TOP + row * (ChipTargets.CHIP_HEIGHT + ChipTargets.ROW_GAP);
      for (float w : widths) {
        out.add(new float[] {x, top, x + w, top + ChipTargets.CHIP_HEIGHT});
        x += w + ChipTargets.GAP;
      }
    }
    return out.toArray(new float[0][]);
  }

  static float height (int rows) {
    return ChipTargets.TOUCH + (rows - 1) * (ChipTargets.CHIP_HEIGHT + ChipTargets.ROW_GAP);
  }

  static int hit (float[][] r, float x, float y) {
    return ChipTargets.hit(r, x, y, ChipTargets.TOUCH / 2f, ChipTargets.GAP / 2f);
  }

  @Test public void rowsStandAWholeTargetApart () {
    assertTrue(ChipTargets.CHIP_HEIGHT + ChipTargets.ROW_GAP >= ChipTargets.TOUCH);
  }

  @Test public void everyChipInEveryRowIsA48dpTarget () {
    for (int rows = 1; rows <= 3; rows++) {
      float[][] r = lay(rows, 88f, 76f, 90f);
      for (int i = 0; i < r.length; i++) {
        // the 48 dp band its row stands in, at the chip's middle and both its ends
        float cy = (r[i][1] + r[i][3]) / 2f;
        for (float x : new float[] {r[i][0] + 1f, (r[i][0] + r[i][2]) / 2f, r[i][2] - 1f}) {
          float from = cy - ChipTargets.TOUCH / 2f + 0.01f, to = cy + ChipTargets.TOUCH / 2f - 0.01f;
          for (float y = from; y <= to; y += 0.5f) assertEquals(rows + " rows, chip " + i + " at y " + y, i, hit(r, x, y));
        }
      }
    }
  }

  @Test public void theWholeViewFindsAChipAndNothingBesideIt () {
    float[][] r = lay(2, 88f, 76f);
    // the first row's target reaches the view's top, the last row's its bottom
    assertEquals(0, hit(r, 50f, 0f));
    assertEquals(2, hit(r, 50f, height(2)));
    // half the gap each side: the gap between two chips goes to the nearer one
    assertEquals(0, hit(r, r[0][2] + 3f, 20f));
    assertEquals(1, hit(r, r[1][0] - 3f, 20f));
    // far right of the last chip, past its half-gap: none
    assertEquals(-1, hit(r, r[1][2] + ChipTargets.GAP, 20f));
    assertEquals(-1, hit(new float[0][], 1f, 1f));
  }
}

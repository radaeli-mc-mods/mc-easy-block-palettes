package com.radaeli.easyblockpalettes.domain;

import static com.radaeli.easyblockpalettes.domain.Palette.*;
import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class HarmoniesTest {
  @Test
  public void hueRotationMatchesTheHslWheel() {
    assertEquals(0x00ffff, Colors.rotateHue(0xff0000, 180));
    assertEquals(0x00ff00, Colors.rotateHue(0xff0000, 120));
    assertEquals(0x0000ff, Colors.rotateHue(0xff0000, 240));
    assertEquals(0x80ff00, Colors.rotateHue(0xff0000, 90));
    assertEquals(0xff0000, Colors.rotateHue(0xff0000, 360));
  }

  @Test
  public void hueRotationPreservesSaturationAndLightness() {
    double[] base = Colors.hsl(0xe6c5bf);
    for (int degrees = 0; degrees < 360; degrees += 30) {
      double[] rotated = Colors.hsl(Colors.rotateHue(0xe6c5bf, degrees));
      assertEquals((base[0] + degrees) % 360, rotated[0], 2);
      assertEquals(base[1], rotated[1], .03);
      assertEquals(base[2], rotated[2], .01);
    }
  }

  @Test
  public void baseHueWeighsTwiceTheOthers() {
    assertArrayEquals(new int[] {3, 2}, Harmonies.distribute(2, 5));
    assertArrayEquals(new int[] {3, 1, 1}, Harmonies.distribute(3, 5));
    assertArrayEquals(new int[] {1, 1, 1, 1}, Harmonies.distribute(4, 4));
    assertArrayEquals(new int[] {3, 2, 2, 1}, Harmonies.distribute(4, 8));
  }

  @Test
  public void fewerSlotsThanPolesKeepThePriorityPoles() {
    assertArrayEquals(new int[] {1, 1, 0, 0}, Harmonies.distribute(4, 2));
    int[] plan = Harmonies.plan(0xff0000, Harmony.SQUARE, 2);
    var hues = Arrays.stream(plan).mapToDouble(rgb -> Colors.hsl(rgb)[0]).sorted().toArray();
    assertEquals(0, hues[0], 2);
    assertEquals(180, hues[1], 2);
  }

  @Test
  public void everyPoleAppearsWhenSlotsAllow() {
    for (var harmony : Harmony.values()) {
      double[] poles = harmony.poles();
      for (int count = poles.length; count <= 8; count++) {
        int[] plan = Harmonies.plan(0x3a7bd5, harmony, count);
        assertEquals(count, plan.length);
        for (double pole : poles) {
          double expected = (Colors.hsl(0x3a7bd5)[0] + pole + 360) % 360;
          assertTrue(
              harmony + " " + count + " misses pole " + pole,
              Arrays.stream(plan).anyMatch(rgb -> hueDistance(Colors.hsl(rgb)[0], expected) < 12));
        }
      }
    }
  }

  @Test
  public void targetsAreDistinct() {
    for (var harmony : Harmony.values())
      for (int count = 2; count <= 8; count++)
        assertEquals(
            harmony + " " + count,
            count,
            Arrays.stream(Harmonies.plan(0x3a7bd5, harmony, count)).distinct().count());
  }

  @Test
  public void monochromaticIsALightnessLadder() {
    int[] plan = Harmonies.plan(0x3a7bd5, Harmony.MONOCHROMATIC, 8);
    for (int i = 1; i < plan.length; i++)
      assertTrue(Colors.lab(plan[i]).l() > Colors.lab(plan[i - 1]).l());
    assertTrue(Colors.lab(plan[7]).l() <= .951);
    assertTrue(Colors.lab(plan[0]).l() >= .119);
  }

  @Test
  public void poleGroupsStayTogether() {
    int[] plan = Harmonies.plan(0xff0000, Harmony.COMPLEMENTARY, 5);
    // Signed wheel order puts the base (0°) group before its complement (180°).
    for (int i = 0; i < 3; i++) assertTrue(hueDistance(Colors.hsl(plan[i])[0], 0) < 12);
    for (int i = 3; i < 5; i++) assertTrue(hueDistance(Colors.hsl(plan[i])[0], 180) < 12);
  }

  @Test
  public void locksClaimTheirNearestTargetAndFreeSlotsKeepWheelOrder() {
    int[] plan = {0xaa0000, 0xff0000, 0xff6060, 0x00aaaa, 0x00ffff};
    var claims = new LinkedHashMap<Integer, Integer>();
    claims.put(4, 0xff0000);
    claims.put(0, 0x00f0f0);
    int[] assigned = Harmonies.assign(plan, claims);
    assertEquals(0xff0000, assigned[4]);
    assertEquals(0x00ffff, assigned[0]);
    assertEquals(0xaa0000, assigned[1]);
    assertEquals(0xff6060, assigned[2]);
    assertEquals(0x00aaaa, assigned[3]);
  }

  @Test
  public void withoutClaimsTheAssignmentIsThePlan() {
    int[] plan = Harmonies.plan(0x3a7bd5, Harmony.TETRADIC, 6);
    assertArrayEquals(plan, Harmonies.assign(plan, new LinkedHashMap<>()));
  }

  @Test
  public void strictTargetsDoNotDrift() {
    for (long seed = 0; seed < 20; seed++)
      assertEquals(0x3a7bd5, Harmonies.vary(0x3a7bd5, 0, seed));
  }

  @Test
  public void freeDriftIsBoundedAndReproducible() {
    var base = Colors.lab(0x3a7bd5);
    var seen = new HashSet<Integer>();
    for (long seed = 0; seed < 200; seed++) {
      int rgb = Harmonies.vary(0x3a7bd5, 1, seed);
      assertEquals(rgb, Harmonies.vary(0x3a7bd5, 1, seed));
      seen.add(rgb);
      var c = Colors.lab(rgb);
      // Gamut clipping on the way back to sRGB adds a little slack to the nominal bounds.
      assertEquals(base.l(), c.l(), .14);
      assertTrue(c.chroma() >= base.chroma() * .45 && c.chroma() <= base.chroma() * 1.12);
      double hue = Math.toDegrees(Math.abs(c.hue() - base.hue()));
      assertTrue(Math.min(hue, 360 - hue) <= 12);
    }
    assertTrue(seen.size() > 150);
  }

  private static double hueDistance(double a, double b) {
    double d = Math.abs(a - b) % 360;
    return Math.min(d, 360 - d);
  }
}

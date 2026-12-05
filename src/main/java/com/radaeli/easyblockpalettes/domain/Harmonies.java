package com.radaeli.easyblockpalettes.domain;

import static com.radaeli.easyblockpalettes.domain.Palette.*;

import java.util.*;
import java.util.stream.IntStream;

/**
 * Plans one target color per slot: hues come from the harmony poles on the HSL wheel, and slots
 * beyond the pole count become shades/tints of their pole along OKLab lightness.
 */
public final class Harmonies {
  private Harmonies() {}

  private static final double NEUTRAL = .025, MIN_L = .12, MAX_L = .95;

  public static int[] plan(int base, Harmony scheme, int count) {
    double step = scheme == Harmony.SIMILAR ? .02 : .1;
    // Neutral anchors have no meaningful hue: vary their luminance instead of inventing one.
    if (Colors.lab(base).chroma() < NEUTRAL) return ladder(base, count, step);
    double[] poles = scheme.poles();
    int[] sizes = distribute(poles.length, count);
    var order =
        IntStream.range(0, poles.length)
            .filter(p -> sizes[p] > 0)
            .boxed()
            .sorted(Comparator.comparingDouble(p -> signed(poles[p])))
            .toList();
    int[] result = new int[count];
    int at = 0;
    for (int p : order)
      for (int rgb : ladder(Colors.rotateHue(base, poles[p]), sizes[p], step)) result[at++] = rgb;
    return result;
  }

  /**
   * Maps planned targets to slots. Each claim (slot → locked color, base first) takes its nearest
   * unclaimed target; the remaining slots receive the remaining targets in wheel order.
   */
  public static int[] assign(int[] plan, SequencedMap<Integer, Integer> claims) {
    var free = new ArrayList<Integer>();
    for (int k = 0; k < plan.length; k++) free.add(k);
    int[] result = new int[plan.length];
    for (var claim : claims.entrySet()) {
      var color = Colors.lab(claim.getValue());
      Integer nearest =
          free.stream()
              .min(Comparator.comparingDouble(k -> Colors.distance(color, Colors.lab(plan[k]))))
              .orElseThrow();
      free.remove(nearest);
      result[claim.getKey()] = plan[nearest];
    }
    int next = 0;
    for (int i = 0; i < plan.length; i++)
      if (!claims.containsKey(i)) result[i] = plan[free.get(next++)];
    return result;
  }

  /**
   * Free-mode drift toward shades, tints and tones: ΔL ±0.12, chroma ×0.5–1.1 and hue ±10°, all
   * scaled by amplitude. The same seed yields the same drift, so anchors sharing a slot agree.
   */
  public static int vary(int rgb, double amplitude, long seed) {
    if (amplitude <= 0) return rgb;
    var random = new Random(seed);
    var c = Colors.lab(rgb);
    double light = c.l() + amplitude * (random.nextDouble() * .24 - .12);
    double chroma = c.chroma() * (1 + amplitude * (random.nextDouble() * .6 - .5));
    double hue = c.hue() + amplitude * Math.toRadians(random.nextDouble() * 20 - 10);
    return Colors.rgb(
        new Colors.Lab(
            Math.clamp(light, MIN_L, MAX_L), chroma * Math.cos(hue), chroma * Math.sin(hue)));
  }

  /**
   * Largest-remainder split of slots among the first poles, the base pole weighing twice the
   * others. Every used pole gets at least one slot.
   */
  static int[] distribute(int poles, int count) {
    int used = Math.min(poles, count), assigned = 0;
    int[] sizes = new int[poles];
    double[] remainders = new double[poles];
    for (int p = 0; p < used; p++) {
      double exact = count * (p == 0 ? 2.0 : 1.0) / (used + 1);
      sizes[p] = (int) exact;
      remainders[p] = exact - sizes[p];
      assigned += sizes[p];
    }
    var byRemainder =
        IntStream.range(0, used)
            .boxed()
            .sorted(Comparator.comparingDouble((Integer p) -> -remainders[p]))
            .toList();
    for (int i = 0; assigned < count; i++, assigned++) sizes[byRemainder.get(i)]++;
    return sizes;
  }

  /** Dark to light around the pole: 0, +s, −s, +2s, … shifted to stay within the usable range. */
  private static int[] ladder(int rgb, int count, double step) {
    var c = Colors.lab(rgb);
    double s = count > 1 ? Math.min(step, (MAX_L - MIN_L) / (count - 1)) : step;
    double[] offsets = new double[count];
    for (int k = 1; k < count; k++) offsets[k] = (k % 2 == 1 ? 1 : -1) * ((k + 1) / 2) * s;
    Arrays.sort(offsets);
    double low = c.l() + offsets[0], high = c.l() + offsets[count - 1];
    double shift = high > MAX_L ? MAX_L - high : low < MIN_L ? MIN_L - low : 0;
    int[] result = new int[count];
    for (int k = 0; k < count; k++)
      result[k] =
          Colors.rgb(
              new Colors.Lab(Math.clamp(c.l() + offsets[k] + shift, MIN_L, MAX_L), c.a(), c.b()));
    return result;
  }

  private static double signed(double degrees) {
    double d = (degrees % 360 + 360) % 360;
    return d > 180 ? d - 360 : d;
  }
}

package com.radaeli.easyblockpalettes.domain;

import static com.radaeli.easyblockpalettes.domain.Palette.*;

import java.util.*;

/** Weighted deterministic farthest-point K-Means. Input histograms contain no Minecraft objects. */
public final class Quantizer {
  private Quantizer() {}

  public static List<Swatch> quantize(Map<Integer, Double> histogram) {
    var entries =
        histogram.entrySet().stream()
            .filter(e -> Double.isFinite(e.getValue()) && e.getValue() > 0)
            .sorted(Map.Entry.comparingByKey())
            .toList();
    if (entries.isEmpty()) throw new IllegalArgumentException("No opaque samples");
    var points = entries.stream().map(e -> Colors.lab(e.getKey())).toList();
    var centers = new ArrayList<Colors.Lab>();
    int dominant = 0;
    for (int i = 1; i < entries.size(); i++)
      if (entries.get(i).getValue() > entries.get(dominant).getValue()) dominant = i;
    centers.add(points.get(dominant));
    while (centers.size() < Math.min(5, points.size())) {
      double best = 0;
      int next = -1;
      for (int i = 0; i < points.size(); i++) {
        var p = points.get(i);
        double d = centers.stream().mapToDouble(c -> Colors.distance(p, c)).min().orElse(0);
        double score = d * d * entries.get(i).getValue();
        if (score > best) {
          best = score;
          next = i;
        }
      }
      if (next < 0 || best < 1e-12) break;
      centers.add(points.get(next));
    }
    double[] masses = new double[centers.size()];
    for (int iteration = 0; iteration < 24; iteration++) {
      double[][] sums = new double[centers.size()][3];
      Arrays.fill(masses, 0);
      for (int i = 0; i < points.size(); i++) {
        int closest = 0;
        double best = Double.POSITIVE_INFINITY;
        for (int k = 0; k < centers.size(); k++) {
          double d = Colors.distance(points.get(i), centers.get(k));
          if (d < best) {
            best = d;
            closest = k;
          }
        }
        double w = entries.get(i).getValue();
        var p = points.get(i);
        masses[closest] += w;
        sums[closest][0] += p.l() * w;
        sums[closest][1] += p.a() * w;
        sums[closest][2] += p.b() * w;
      }
      double movement = 0;
      for (int k = 0; k < centers.size(); k++)
        if (masses[k] > 0) {
          var c =
              new Colors.Lab(
                  sums[k][0] / masses[k], sums[k][1] / masses[k], sums[k][2] / masses[k]);
          movement += Colors.distance(centers.get(k), c);
          centers.set(k, c);
        }
      if (movement < 1e-8) break;
    }
    double total = Arrays.stream(masses).sum();
    var result = new ArrayList<Swatch>();
    for (int k = 0; k < centers.size(); k++)
      if (masses[k] > 0) result.add(new Swatch(Colors.rgb(centers.get(k)), masses[k] / total));
    result.sort(
        Comparator.comparingDouble(Swatch::weight).reversed().thenComparingInt(Swatch::rgb));
    return List.copyOf(result);
  }
}

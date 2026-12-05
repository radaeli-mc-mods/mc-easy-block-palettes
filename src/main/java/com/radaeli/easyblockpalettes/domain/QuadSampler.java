package com.radaeli.easyblockpalettes.domain;

import java.util.*;

/** Pure geometry/pixel boundary. Pixels are ARGB, UVs are local to the sprite. */
public final class QuadSampler {
  private QuadSampler() {}

  public record Vertex(double x, double y, double z, double u, double v, int rgb) {}

  public record Image(int width, int height, int[] argb) {
    public Image {
      if (width < 1 || height < 1 || argb.length != width * height)
        throw new IllegalArgumentException("Invalid sprite");
      argb = argb.clone();
    }
  }

  public static Map<Integer, Double> sample(Vertex[] vertices, Image image, int tint) {
    if (vertices.length != 4) throw new IllegalArgumentException("Expected four vertices");
    var result = new TreeMap<Integer, Double>();
    triangle(vertices[0], vertices[1], vertices[2], image, tint, result);
    triangle(vertices[0], vertices[2], vertices[3], image, tint, result);
    return result;
  }

  private static void triangle(
      Vertex a, Vertex b, Vertex c, Image image, int tint, Map<Integer, Double> output) {
    double ax = b.x - a.x,
        ay = b.y - a.y,
        az = b.z - a.z,
        bx = c.x - a.x,
        by = c.y - a.y,
        bz = c.z - a.z;
    double area =
        .5
            * Math.sqrt(
                Math.pow(ay * bz - az * by, 2)
                    + Math.pow(az * bx - ax * bz, 2)
                    + Math.pow(ax * by - ay * bx, 2));
    if (!Double.isFinite(area)) throw new IllegalArgumentException("Invalid geometry");
    if (area < 1e-10) return;
    // Reflection across the diagonal yields 32x32 uniformly distributed barycentric samples.
    for (int y = 0; y < 32; y++)
      for (int x = 0; x < 32; x++) {
        double u = (x + .5) / 32, v = (y + .38196601125) / 32;
        if (u + v > 1) {
          u = 1 - u;
          v = 1 - v;
        }
        double w = 1 - u - v;
        double su = a.u * w + b.u * u + c.u * v, sv = a.v * w + b.v * u + c.v * v;
        if (!Double.isFinite(su)
            || !Double.isFinite(sv)
            || su < -.001
            || su > 1.001
            || sv < -.001
            || sv > 1.001) throw new IllegalArgumentException("UV outside sprite");
        int ix = Math.clamp((int) (su * image.width), 0, image.width - 1),
            iy = Math.clamp((int) (sv * image.height), 0, image.height - 1);
        int argb = image.argb[iy * image.width + ix], alpha = argb >>> 24;
        if (alpha == 0) continue;
        if (alpha != 255) throw new IllegalArgumentException("PARTIAL_ALPHA");
        int rgb = 0;
        for (int shift : new int[] {16, 8, 0}) {
          double vertex =
              ((a.rgb >> shift & 255) * w + (b.rgb >> shift & 255) * u + (c.rgb >> shift & 255) * v)
                  / 255.0;
          int channel =
              (int) Math.round((argb >> shift & 255) * (tint >> shift & 255) / 255.0 * vertex);
          rgb |= channel << shift;
        }
        output.merge(rgb, area / 1024, Double::sum);
      }
  }
}

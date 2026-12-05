package com.radaeli.easyblockpalettes.domain;

/** OKLab/OKLCH transforms with sRGB transfer functions; distance is Euclidean OKLab. */
public final class Colors {
  private Colors() {}

  public record Lab(double l, double a, double b) {
    public double chroma() {
      return Math.hypot(a, b);
    }

    public double hue() {
      return Math.atan2(b, a);
    }
  }

  private static double linear(int c) {
    double s = c / 255.0;
    return s <= .04045 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4);
  }

  private static int srgb(double x) {
    double c = x <= .0031308 ? 12.92 * x : 1.055 * Math.pow(x, 1 / 2.4) - .055;
    return (int) Math.round(Math.clamp(c, 0, 1) * 255);
  }

  public static Lab lab(int rgb) {
    double r = linear(rgb >> 16 & 255), g = linear(rgb >> 8 & 255), b = linear(rgb & 255);
    double l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b);
    double m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b);
    double s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b);
    return new Lab(
        .2104542553 * l + .793617785 * m - .0040720468 * s,
        1.9779984951 * l - 2.428592205 * m + .4505937099 * s,
        .0259040371 * l + .7827717662 * m - .808675766 * s);
  }

  public static int rgb(Lab c) {
    double l = c.l + .3963377774 * c.a + .2158037573 * c.b,
        m = c.l - .1055613458 * c.a - .0638541728 * c.b,
        s = c.l - .0894841775 * c.a - 1.291485548 * c.b;
    l = l * l * l;
    m = m * m * m;
    s = s * s * s;
    return srgb(4.0767416621 * l - 3.3077115913 * m + .2309699292 * s) << 16
        | srgb(-1.2684380046 * l + 2.6097574011 * m - .3413193965 * s) << 8
        | srgb(-.0041960863 * l - .7034186147 * m + 1.707614701 * s);
  }

  public static double distance(Lab a, Lab b) {
    return Math.sqrt(Math.pow(a.l - b.l, 2) + Math.pow(a.a - b.a, 2) + Math.pow(a.b - b.b, 2));
  }

  /** HSL as {hue degrees in [0, 360), saturation, lightness}; the color wheel of design tools. */
  public static double[] hsl(int rgb) {
    double r = (rgb >> 16 & 255) / 255.0, g = (rgb >> 8 & 255) / 255.0, b = (rgb & 255) / 255.0;
    double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
    double l = (max + min) / 2, d = max - min;
    if (d == 0) return new double[] {0, 0, l};
    double h = max == r ? (g - b) / d : max == g ? (b - r) / d + 2 : (r - g) / d + 4;
    return new double[] {(h * 60 % 360 + 360) % 360, d / (1 - Math.abs(2 * l - 1)), l};
  }

  public static int fromHsl(double hue, double saturation, double lightness) {
    double c = (1 - Math.abs(2 * lightness - 1)) * saturation;
    double h = (hue % 360 + 360) % 360 / 60, x = c * (1 - Math.abs(h % 2 - 1));
    double m = lightness - c / 2;
    double[] rgb =
        switch ((int) h) {
          case 0 -> new double[] {c, x, 0};
          case 1 -> new double[] {x, c, 0};
          case 2 -> new double[] {0, c, x};
          case 3 -> new double[] {0, x, c};
          case 4 -> new double[] {x, 0, c};
          default -> new double[] {c, 0, x};
        };
    int result = 0;
    for (int i = 0; i < 3; i++)
      result |= (int) Math.round(Math.clamp(rgb[i] + m, 0, 1) * 255) << 16 - 8 * i;
    return result;
  }

  /** Rotates hue on the HSL wheel, preserving saturation and lightness. */
  public static int rotateHue(int rgb, double degrees) {
    double[] c = hsl(rgb);
    return fromHsl(c[0] + degrees, c[1], c[2]);
  }
}

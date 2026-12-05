package com.radaeli.easyblockpalettes.domain;

import static com.radaeli.easyblockpalettes.domain.QuadSampler.*;
import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class QuadSamplerTest {
  private Vertex[] quad(double end) {
    return new Vertex[] {
      new Vertex(0, 0, 0, 0, 0, 0xffffff),
      new Vertex(1, 0, 0, end, 0, 0xffffff),
      new Vertex(1, 1, 0, end, 1, 0xffffff),
      new Vertex(0, 1, 0, 0, 1, 0xffffff)
    };
  }

  @Test
  public void partialUvDoesNotSampleUnusedHalf() {
    var pixels = new int[] {0xffff0000, 0xff0000ff, 0xffff0000, 0xff0000ff};
    var h = QuadSampler.sample(quad(.5), new Image(2, 2, pixels), 0xffffff);
    assertEquals(Set.of(0xff0000), h.keySet());
    assertEquals(1, h.values().stream().mapToDouble(Double::doubleValue).sum(), 1e-6);
  }

  @Test
  public void tintIsMultiplicative() {
    var h = QuadSampler.sample(quad(1), new Image(1, 1, new int[] {0xffffffff}), 0x458922);
    assertEquals(Set.of(0x458922), h.keySet());
  }

  @Test
  public void transparentPixelsHaveNoWeight() {
    var h =
        QuadSampler.sample(
            quad(1), new Image(2, 2, new int[] {0, 0xffffffff, 0, 0xffffffff}), 0xffffff);
    assertEquals(Set.of(0xffffff), h.keySet());
    assertEquals(.5, h.get(0xffffff), .02);
  }

  @Test(expected = IllegalArgumentException.class)
  public void partialAlphaIsExcluded() {
    QuadSampler.sample(quad(1), new Image(1, 1, new int[] {0x80ffffff}), 0xffffff);
  }

  @Test
  public void geometryAreaControlsWeights() {
    var q = quad(1);
    q[1] = new Vertex(2, 0, 0, 1, 0, 0xffffff);
    q[2] = new Vertex(2, 1, 0, 1, 1, 0xffffff);
    assertEquals(
        2, QuadSampler.sample(q, new Image(1, 1, new int[] {-1}), 0xffffff).get(0xffffff), 1e-6);
  }
}

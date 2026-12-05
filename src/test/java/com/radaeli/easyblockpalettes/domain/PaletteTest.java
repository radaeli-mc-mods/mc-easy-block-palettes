package com.radaeli.easyblockpalettes.domain;

import static com.radaeli.easyblockpalettes.domain.Palette.*;
import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class PaletteTest {
  @Test
  public void allHarmoniesPreserveMultipleLocksAcrossSeeds() {
    var snapshot = snapshot(40);
    for (var harmony : Harmony.values())
      for (int seed = 0; seed < 30; seed++) {
        var draft =
            new Draft(Draft.initial().resize(8).slots(), harmony, Filters.all())
                .withSlot(0, new Slot("test:b0", Lock.BLOCK, null))
                .withSlot(3, new Slot("test:b1", Lock.BLOCK, null))
                .withSlot(5, new Slot(null, Lock.COLOR, 0x327bac));
        var result = PaletteEngine.generate(snapshot, new Request(draft, seed, -1));
        assertFalse(result.partial());
        assertEquals(draft.slots().get(0), result.draft().slots().get(0));
        assertEquals(draft.slots().get(3), result.draft().slots().get(3));
        assertEquals(Integer.valueOf(0x327bac), result.draft().slots().get(5).color());
        assertEquals(8, result.draft().slots().stream().map(Slot::block).distinct().count());
      }
  }

  private Snapshot snapshot(int count) {
    var entries = new TreeMap<String, Entry>();
    for (int i = 0; i < count; i++) {
      String id = "test:b" + i;
      entries.put(
          id,
          new Entry(
              id,
              new Profile(id, List.of(new Swatch((i * 0x173951) & 0xffffff, 1))),
              null,
              Map.of(),
              BlockType.FULL_BLOCK));
    }
    return new Snapshot(7, "fixture", entries);
  }

  @Test
  public void colorRoundTrip() {
    for (int rgb : new int[] {0, 0xffffff, 0xff0000, 0x00ff00, 0x0000ff, 0x807753}) {
      int actual = Colors.rgb(Colors.lab(rgb));
      for (int shift : new int[] {0, 8, 16})
        assertEquals(rgb >> shift & 255, actual >> shift & 255, 1);
    }
  }

  @Test
  public void weightedQuantization() {
    var h = new TreeMap<Integer, Double>();
    h.put(0xff0000, 9d);
    h.put(0x0000ff, 1d);
    var colors = Quantizer.quantize(h);
    assertEquals(2, colors.size());
    assertEquals(0xff0000, colors.getFirst().rgb());
    assertEquals(.9, colors.getFirst().weight(), 1e-8);
    assertEquals(colors, Quantizer.quantize(h));
    assertEquals(1, colors.stream().mapToDouble(Swatch::weight).sum(), 1e-8);
  }

  @Test
  public void quantizationLimitsAndNormalizes() {
    var h = new TreeMap<Integer, Double>();
    for (int i = 0; i < 200; i++) h.put(i * 40001, 1d);
    var colors = Quantizer.quantize(h);
    assertTrue(colors.size() <= 5);
    assertEquals(1, colors.stream().mapToDouble(Swatch::weight).sum(), 1e-8);
  }

  @Test
  public void neutralHarmonyStaysNeutral() {
    for (var harmony : Harmony.values())
      for (int rgb : Harmonies.plan(0x808080, harmony, 5))
        assertTrue(Colors.lab(rgb).chroma() < .001);
  }

  @Test
  public void complementaryHueOpposes() {
    int[] plan = Harmonies.plan(0xa54b43, Harmony.COMPLEMENTARY, 2);
    var first = Colors.lab(plan[0]);
    var second = Colors.lab(plan[1]);
    assertTrue(first.a() * second.a() + first.b() * second.b() < 0);
  }

  @Test
  public void blockAndColorLocksAreExact() {
    var s = snapshot(20);
    var d =
        Draft.initial()
            .withSlot(0, new Slot("test:b0", Lock.BLOCK, null))
            .withSlot(2, new Slot(null, Lock.COLOR, 0xff33aa));
    var request = new Request(d, 123, -1);
    var a = PaletteEngine.generate(s, request);
    assertEquals(a, PaletteEngine.generate(s, request));
    assertEquals(d.slots().getFirst(), a.draft().slots().getFirst());
    assertEquals(Integer.valueOf(0xff33aa), a.draft().slots().get(2).color());
    assertEquals(Lock.COLOR, a.draft().slots().get(2).lock());
    assertEquals(5, a.draft().slots().stream().map(Slot::block).distinct().count());
  }

  @Test
  public void individualRegenerationPreservesEveryOtherPosition() {
    var s = snapshot(20);
    var d =
        PaletteEngine.generate(s, new Request(Draft.initial(), 10, -1))
            .draft()
            .withSlot(3, new Slot("test:b19", Lock.COLOR, 0x123456));
    var r = PaletteEngine.generate(s, new Request(d, 77, 1));
    assertFalse(r.partial());
    for (int i = 0; i < 5; i++)
      if (i != 1) assertEquals(d.slots().get(i), r.draft().slots().get(i));
  }

  @Test
  public void insufficientCandidatesReturnPartial() {
    var r = PaletteEngine.generate(snapshot(2), new Request(Draft.initial(), 1, -1));
    assertTrue(r.partial());
    assertEquals(2, r.draft().slots().stream().filter(s -> s.block() != null).count());
  }

  @Test
  public void noAllowedCandidatesDoesNotChangeDraft() {
    var d =
        new Draft(
            List.of(new Slot("test:b0", Lock.BLOCK, null), Slot.empty()),
            Harmony.SIMILAR,
            new Filters(Set.of("other"), Set.of()));
    var r = PaletteEngine.generate(snapshot(4), new Request(d, 1, -1));
    assertEquals(d, r.draft());
    assertTrue(r.partial());
    assertFalse(r.issues().isEmpty());
  }

  @Test
  public void filtersApplyToAllSuggestions() {
    var d =
        new Draft(
            Draft.initial().slots(),
            Harmony.ANALOGOUS,
            new Filters(Set.of("test"), Set.of("test:b0", "test:b1")));
    var r = PaletteEngine.generate(snapshot(20), new Request(d, 1, -1));
    for (var slot : r.draft().slots()) assertTrue(d.filters().acceptsId(slot.block()));
  }

  @Test
  public void missingReferenceMustBeCorrected() {
    var d = Draft.initial().withSlot(0, new Slot("missing:block", Lock.NONE, null));
    assertEquals(d, PaletteEngine.generate(snapshot(20), new Request(d, 1, -1)).draft());
  }

  @Test
  public void tinyAccentDoesNotJustifyMatch() {
    var mostlyBlue =
        new Profile("b", List.of(new Swatch(0x0000ff, .99), new Swatch(0xff0000, .01)));
    var mostlyRed = new Profile("r", List.of(new Swatch(0xff0000, .9), new Swatch(0x0000ff, .1)));
    assertTrue(
        PaletteEngine.colorScore(mostlyRed, 0xff0000)
            < PaletteEngine.colorScore(mostlyBlue, 0xff0000));
  }

  @Test
  public void strictVariationIgnoresTheSeedOnceAnchored() {
    var s = snapshot(40);
    for (var harmony : Harmony.values()) {
      var d =
          new Draft(Draft.initial().slots(), harmony, Filters.all(), Variation.STRICT)
              .withSlot(0, new Slot("test:b3", Lock.BLOCK, null));
      var first = PaletteEngine.generate(s, new Request(d, 1, -1)).draft();
      for (long seed = 2; seed < 20; seed++)
        assertEquals(
            harmony.name(), first, PaletteEngine.generate(s, new Request(d, seed, -1)).draft());
    }
  }

  @Test
  public void freeVariationExploresAlternatives() {
    var s = snapshot(40);
    var d =
        new Draft(Draft.initial().slots(), Harmony.COMPLEMENTARY, Filters.all(), Variation.FREE)
            .withSlot(0, new Slot("test:b3", Lock.BLOCK, null));
    var palettes = new HashSet<List<Slot>>();
    for (long seed = 0; seed < 20; seed++)
      palettes.add(PaletteEngine.generate(s, new Request(d, seed, -1)).draft().slots());
    assertTrue(palettes.size() > 1);
  }

  @Test
  public void draftEditsKeepVariationAndPriority() {
    var d = Draft.initial().withVariation(Variation.STRICT).withPriority(Priority.CONTAINS);
    assertEquals(Variation.FREE, Draft.initial().variation());
    assertEquals(Priority.BALANCED, Draft.initial().priority());
    for (var edited :
        List.of(
            d.withHarmony(Harmony.TRIADIC),
            d.withFilters(Filters.all()),
            d.resize(7),
            d.withSlot(1, Slot.empty()))) {
      assertEquals(Variation.STRICT, edited.variation());
      assertEquals(Priority.CONTAINS, edited.priority());
    }
  }

  // Gray texture with a clear red accent versus a uniformly muted red block.
  private static final Profile ACCENT =
      new Profile("test:accent", List.of(new Swatch(0x808080, .7), new Swatch(0xff0000, .3)));
  private static final Profile MUTED = new Profile("test:muted", List.of(new Swatch(0xb05050, 1)));

  @Test
  public void containsPrefersAClearAccent() {
    assertTrue(
        PaletteEngine.colorScore(ACCENT, 0xff0000, Priority.CONTAINS)
            < PaletteEngine.colorScore(MUTED, 0xff0000, Priority.CONTAINS));
  }

  @Test
  public void predominantPrefersTheMainColor() {
    assertTrue(
        PaletteEngine.colorScore(MUTED, 0xff0000, Priority.PREDOMINANT)
            < PaletteEngine.colorScore(ACCENT, 0xff0000, Priority.PREDOMINANT));
  }

  @Test
  public void containsIgnoresSpecks() {
    var speck =
        new Profile("test:speck", List.of(new Swatch(0x808080, .95), new Swatch(0xff0000, .05)));
    assertTrue(
        PaletteEngine.colorScore(MUTED, 0xff0000, Priority.CONTAINS)
            < PaletteEngine.colorScore(speck, 0xff0000, Priority.CONTAINS));
  }

  @Test
  public void relevantColorsAreNeverEmpty() {
    var colors = new ArrayList<Swatch>();
    for (int i = 0; i < 10; i++) colors.add(new Swatch(i * 0x111111, .1));
    var relevant = PaletteEngine.relevant(new Profile("test:noise", colors));
    assertEquals(List.of(colors.getFirst()), relevant);
  }

  @Test
  public void colorSearchFollowsPriority() {
    var entries = new TreeMap<String, Entry>();
    for (var p : List.of(ACCENT, MUTED))
      entries.put(p.id(), new Entry(p.id(), p, null, Map.of(), BlockType.FULL_BLOCK));
    var s = new Snapshot(1, "priority", entries);
    assertEquals(
        "test:accent",
        PaletteEngine.search(s, Filters.all(), 0xff0000, null, 1, Priority.CONTAINS)
            .getFirst()
            .id());
    assertEquals(
        "test:muted",
        PaletteEngine.search(s, Filters.all(), 0xff0000, null, 1, Priority.PREDOMINANT)
            .getFirst()
            .id());
  }

  @Test
  public void everyPriorityGeneratesCompletePalettes() {
    var s = snapshot(40);
    for (var priority : Priority.values())
      for (var variation : Variation.values())
        for (long seed = 0; seed < 10; seed++) {
          var d =
              new Draft(
                  Draft.initial().slots(), Harmony.TRIADIC, Filters.all(), variation, priority);
          var r = PaletteEngine.generate(s, new Request(d, seed, -1));
          assertFalse(r.partial());
          assertEquals(priority, r.draft().priority());
          assertEquals(5, r.draft().slots().stream().map(Slot::block).distinct().count());
        }
  }

  @Test
  public void strictContainsAnchorsOnTheDominantColor() {
    var s = snapshot(40);
    var d =
        new Draft(
                Draft.initial().slots(),
                Harmony.COMPLEMENTARY,
                Filters.all(),
                Variation.STRICT,
                Priority.CONTAINS)
            .withSlot(0, new Slot("test:b3", Lock.BLOCK, null));
    var first = PaletteEngine.generate(s, new Request(d, 1, -1)).draft();
    for (long seed = 2; seed < 20; seed++)
      assertEquals(first, PaletteEngine.generate(s, new Request(d, seed, -1)).draft());
  }

  private static double hueOf(int rgb) {
    return Colors.hsl(rgb)[0];
  }

  private static double hueDistance(double a, double b) {
    double d = Math.abs(a - b) % 360;
    return Math.min(d, 360 - d);
  }

  @Test
  public void secondLockOccupiesItsPoleInsteadOfAveraging() {
    var d =
        new Draft(
                Draft.initial().slots(),
                Harmony.COMPLEMENTARY,
                Filters.all(),
                Variation.STRICT,
                Priority.BALANCED)
            .withSlot(0, new Slot(null, Lock.COLOR, 0xd03030))
            .withSlot(3, new Slot(null, Lock.COLOR, 0x30c0d0));
    var r = PaletteEngine.generate(snapshot(40), new Request(d, 5, -1));
    assertFalse(r.partial());
    var free = List.of(1, 2, 4);
    long red = free.stream().filter(i -> hueDistance(hueOf(r.targets().get(i)), 0) < 15).count();
    long cyan = free.stream().filter(i -> hueDistance(hueOf(r.targets().get(i)), 180) < 15).count();
    // Five complementary slots split 3 + 2: one locked slot on each pole leaves 2 + 1.
    assertEquals(2, red);
    assertEquals(1, cyan);
  }

  @Test
  public void resultReportsTheColorEachSlotAimedAt() {
    var d =
        Draft.initial()
            .withSlot(0, new Slot("test:b0", Lock.BLOCK, null))
            .withSlot(2, new Slot(null, Lock.COLOR, 0x123456));
    var r = PaletteEngine.generate(snapshot(20), new Request(d, 9, -1));
    assertEquals(5, r.targets().size());
    assertNull(r.targets().get(0));
    assertEquals(Integer.valueOf(0x123456), r.targets().get(2));
    for (int i : new int[] {1, 3, 4}) assertNotNull(r.targets().get(i));
  }

  @Test
  public void individualRegenerationReportsOnlyItsSlot() {
    var s = snapshot(20);
    var d = PaletteEngine.generate(s, new Request(Draft.initial(), 3, -1)).draft();
    var r = PaletteEngine.generate(s, new Request(d, 4, 2));
    for (int i = 0; i < 5; i++) assertEquals(i == 2, r.targets().get(i) != null);
  }

  @Test
  public void similarWithOnlyColorLocksAimsAtTheColor() {
    var d =
        new Draft(Draft.initial().slots(), Harmony.SIMILAR, Filters.all())
            .withSlot(0, new Slot(null, Lock.COLOR, 0x3a7bd5));
    var r = PaletteEngine.generate(snapshot(40), new Request(d, 1, -1));
    assertFalse(r.partial());
    assertEquals(5, r.draft().slots().stream().map(Slot::block).distinct().count());
  }

  @Test(expected = IllegalArgumentException.class)
  public void resizeCannotRemoveLock() {
    Draft.initial().withSlot(4, new Slot("test:b0", Lock.BLOCK, null)).resize(4);
  }

  @Test
  public void unlockedTrailingSlotsCanBeRemoved() {
    assertEquals(2, Draft.initial().resize(2).slots().size());
    assertEquals(8, Draft.initial().resize(8).slots().size());
  }
}

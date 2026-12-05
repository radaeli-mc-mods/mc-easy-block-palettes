package com.radaeli.easyblockpalettes.domain;

import static com.radaeli.easyblockpalettes.domain.Palette.*;
import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class TypeFiltersTest {
  private Entry entry(String id, BlockType type) {
    return new Entry(id, new Profile(id, List.of(new Swatch(0x808080, 1))), null, Map.of(), type);
  }

  private Snapshot catalog() {
    var entries = new TreeMap<String, Entry>();
    for (var type : BlockType.values()) {
      String id = "test:" + type.name().toLowerCase(Locale.ROOT);
      entries.put(id, entry(id, type));
    }
    entries.put("other:full", entry("other:full", BlockType.FULL_BLOCK));
    return new Snapshot(1, "types", entries);
  }

  @Test
  public void defaultOnlyFullBlocksAndAllIsExplicit() {
    assertEquals(Set.of(BlockType.FULL_BLOCK), Draft.initial().filters().allowedTypes());
    assertEquals(BlockType.values().length, Filters.all().allowedTypes().size());
  }

  @Test
  public void emptyMeansNoneAndFiltersIntersect() {
    var s = catalog();
    assertTrue(
        PaletteEngine.search(s, new Filters(Set.of(), Set.of(), Set.of()), null, null, 100)
            .isEmpty());
    var f =
        new Filters(
            Set.of("test"),
            Set.of("test:stairs"),
            Set.of(BlockType.SLAB, BlockType.STAIRS, BlockType.FULL_BLOCK));
    assertEquals(
        Set.of("test:slab", "test:full_block"),
        new HashSet<>(
            PaletteEngine.search(s, f, null, null, 100).stream().map(Match::id).toList()));
  }

  @Test
  public void lockedAnchorSurvivesEveryKindOfFilter() {
    var s = catalog();
    var f =
        new Filters(Set.of("test"), Set.of("other:full"), Set.of(BlockType.SLAB, BlockType.STAIRS));
    var d =
        new Draft(
            List.of(new Slot("other:full", Lock.BLOCK, null), Slot.empty()), Harmony.SIMILAR, f);
    var result = PaletteEngine.generate(s, new Request(d, 6, -1));
    assertFalse(result.partial());
    assertEquals(d.slots().getFirst(), result.draft().slots().getFirst());
    assertTrue(f.accepts(s.catalog().get(result.draft().slots().get(1).block())));
  }

  @Test
  public void individualPreservesOtherPositionsOutsideFilter() {
    var s = catalog();
    var f = new Filters(Set.of(), Set.of(), Set.of(BlockType.SLAB));
    var d =
        new Draft(
            List.of(
                new Slot("test:stairs", Lock.NONE, null),
                new Slot("test:full_block", Lock.COLOR, 0x808080)),
            Harmony.SIMILAR,
            f);
    var result = PaletteEngine.generate(s, new Request(d, 1, 1));
    assertFalse(result.partial());
    assertEquals(d.slots().getFirst(), result.draft().slots().getFirst());
    assertEquals("test:slab", result.draft().slots().get(1).block());
    assertEquals(Integer.valueOf(0x808080), result.draft().slots().get(1).color());
  }

  @Test
  public void allProtectedDoesNotNeedCandidates() {
    var d =
        new Draft(
            List.of(
                new Slot("test:stairs", Lock.BLOCK, null), new Slot("test:slab", Lock.BLOCK, null)),
            Harmony.ANALOGOUS,
            new Filters(Set.of(), Set.of(), Set.of()));
    var result = PaletteEngine.generate(catalog(), new Request(d, 1, -1));
    assertEquals(d, result.draft());
    assertFalse(result.partial());
  }

  @Test
  public void missingAnchorStillFails() {
    var d = Draft.initial().withSlot(0, new Slot("missing:block", Lock.BLOCK, null));
    assertTrue(PaletteEngine.generate(catalog(), new Request(d, 1, -1)).partial());
  }
}

package com.radaeli.easyblockpalettes.domain;

import java.util.*;

/** Immutable, renderer-independent service contracts. RGB values are opaque 24-bit sRGB. */
public final class Palette {
  private Palette() {}

  public enum Lock {
    NONE,
    BLOCK,
    COLOR
  }

  public enum BlockType {
    FULL_BLOCK,
    SLAB,
    STAIRS,
    FENCE,
    FENCE_GATE,
    WALL,
    DOOR,
    TRAPDOOR,
    PANE,
    OTHER
  }

  /** Hue offsets in HSL degrees, in priority order: with fewer slots than poles, the first win. */
  public enum Harmony {
    SIMILAR(0),
    MONOCHROMATIC(0),
    ANALOGOUS(0, -30, 30),
    COMPLEMENTARY(0, 180),
    SPLIT_COMPLEMENTARY(0, 150, 210),
    TRIADIC(0, 120, 240),
    TETRADIC(0, 180, 60, 240),
    SQUARE(0, 180, 90, 270);

    private final double[] poles;

    Harmony(double... poles) {
      this.poles = poles;
    }

    public double[] poles() {
      return poles.clone();
    }
  }

  /** How far targets may drift from the exact harmony; 0 also disables picking among near-ties. */
  public enum Variation {
    STRICT(0),
    FREE(1);

    private final double amplitude;

    Variation(double amplitude) {
      this.amplitude = amplitude;
    }

    public double amplitude() {
      return amplitude;
    }
  }

  /**
   * How a block is ranked against a target color: its whole texture, its dominant color, or any
   * color covering a relevant share of it.
   */
  public enum Priority {
    BALANCED,
    PREDOMINANT,
    CONTAINS
  }

  public record Swatch(int rgb, double weight, Colors.Lab lab) {
    public Swatch(int rgb, double weight) {
      this(rgb, weight, null);
    }

    public Swatch {
      rgb &= 0xffffff;
      if (!Double.isFinite(weight) || weight <= 0)
        throw new IllegalArgumentException("Invalid weight");
      lab = Colors.lab(rgb);
    }
  }

  public record Profile(String id, List<Swatch> colors) {
    public Profile {
      Objects.requireNonNull(id);
      colors = List.copyOf(colors);
      if (colors.isEmpty()) throw new IllegalArgumentException("Empty profile");
    }

    public int dominant() {
      return colors.getFirst().rgb();
    }
  }

  public record Entry(
      String id, Profile profile, String exclusion, Map<String, String> evidence, BlockType type) {
    public Entry(String id, Profile profile, String exclusion) {
      this(id, profile, exclusion, Map.of(), BlockType.OTHER);
    }

    public Entry(String id, Profile profile, String exclusion, Map<String, String> evidence) {
      this(id, profile, exclusion, evidence, BlockType.OTHER);
    }

    public Entry {
      Objects.requireNonNull(id);
      Objects.requireNonNull(type);
      evidence = evidence == null ? Map.of() : Map.copyOf(evidence);
      if ((profile == null) == (exclusion == null))
        throw new IllegalArgumentException("Exactly one outcome required");
    }

    public boolean eligible() {
      return profile != null;
    }
  }

  public record Snapshot(long generation, String fingerprint, Map<String, Entry> catalog) {
    public Snapshot {
      catalog = Collections.unmodifiableMap(new TreeMap<>(catalog));
    }

    public List<Profile> profiles() {
      return catalog.values().stream().filter(Entry::eligible).map(Entry::profile).toList();
    }
  }

  public record Slot(String block, Lock lock, Integer color) {
    public Slot {
      Objects.requireNonNull(lock);
      if (lock == Lock.BLOCK && block == null || lock == Lock.COLOR && color == null)
        throw new IllegalArgumentException("Lock needs a reference");
      if (color != null) color &= 0xffffff;
    }

    public static Slot empty() {
      return new Slot(null, Lock.NONE, null);
    }
  }

  public record Filters(Set<String> namespaces, Set<String> ignored, Set<BlockType> allowedTypes) {
    public Filters(Set<String> namespaces, Set<String> ignored) {
      this(namespaces, ignored, EnumSet.allOf(BlockType.class));
    }

    public Filters {
      namespaces = Set.copyOf(namespaces);
      ignored = Set.copyOf(ignored);
      // Missing field in a legacy draft means the previous unrestricted behavior.
      allowedTypes =
          allowedTypes == null
              ? Set.copyOf(EnumSet.allOf(BlockType.class))
              : Set.copyOf(allowedTypes);
    }

    public static Filters all() {
      return new Filters(Set.of(), Set.of(), EnumSet.allOf(BlockType.class));
    }

    public static Filters initial() {
      return new Filters(Set.of(), Set.of(), Set.of(BlockType.FULL_BLOCK));
    }

    public boolean acceptsId(String id) {
      return id != null
          && !ignored.contains(id)
          && (namespaces.isEmpty() || namespaces.contains(id.split(":", 2)[0]));
    }

    public boolean accepts(Entry entry) {
      return entry != null && acceptsId(entry.id()) && allowedTypes.contains(entry.type());
    }
  }

  public record Draft(
      List<Slot> slots, Harmony harmony, Filters filters, Variation variation, Priority priority) {
    public Draft(List<Slot> slots, Harmony harmony, Filters filters) {
      this(slots, harmony, filters, Variation.FREE, Priority.BALANCED);
    }

    public Draft(List<Slot> slots, Harmony harmony, Filters filters, Variation variation) {
      this(slots, harmony, filters, variation, Priority.BALANCED);
    }

    public Draft {
      slots = List.copyOf(slots);
      Objects.requireNonNull(harmony);
      Objects.requireNonNull(filters);
      // Missing fields in a legacy draft keep the previous behavior: varied, whole-texture ranking.
      if (variation == null) variation = Variation.FREE;
      if (priority == null) priority = Priority.BALANCED;
      if (slots.size() < 2 || slots.size() > 8)
        throw new IllegalArgumentException("2–8 slots required");
    }

    public static Draft initial() {
      return new Draft(Collections.nCopies(5, Slot.empty()), Harmony.ANALOGOUS, Filters.initial());
    }

    public Draft withSlot(int index, Slot slot) {
      var copy = new ArrayList<>(slots);
      copy.set(index, slot);
      return withSlots(copy);
    }

    public Draft withSlots(List<Slot> value) {
      return new Draft(value, harmony, filters, variation, priority);
    }

    public Draft withHarmony(Harmony value) {
      return new Draft(slots, value, filters, variation, priority);
    }

    public Draft withFilters(Filters value) {
      return new Draft(slots, harmony, value, variation, priority);
    }

    public Draft withVariation(Variation value) {
      return new Draft(slots, harmony, filters, value, priority);
    }

    public Draft withPriority(Priority value) {
      return new Draft(slots, harmony, filters, variation, value);
    }

    public Draft resize(int count) {
      if (count < slots.size()
          && slots.subList(count, slots.size()).stream().anyMatch(s -> s.lock() != Lock.NONE))
        throw new IllegalArgumentException("Unlock trailing slots first");
      var copy = new ArrayList<>(slots);
      while (copy.size() > count) copy.removeLast();
      while (copy.size() < count) copy.add(Slot.empty());
      return withSlots(copy);
    }
  }

  /** targetSlot=-1 regenerates globally; other positions are preserved in an individual request. */
  public record Request(Draft draft, long seed, int targetSlot) {
    public Request {
      if (targetSlot < -1 || targetSlot >= draft.slots().size())
        throw new IllegalArgumentException("Invalid target slot");
    }
  }

  /** A reason generation could not fully succeed. slot is 1-based, or 0 when not about one slot. */
  public record Issue(Code code, int slot, String block) {
    public enum Code {
      UNAVAILABLE_REFERENCE,
      DUPLICATE_BLOCK,
      NO_CANDIDATES,
      INSUFFICIENT_CANDIDATES
    }
  }

  /** targets holds, per slot, the color generation aimed at; null where nothing was generated. */
  public record Result(
      long generation, Draft draft, List<Issue> issues, boolean partial, List<Integer> targets) {
    public Result(long generation, Draft draft, List<Issue> issues, boolean partial) {
      this(generation, draft, issues, partial, Collections.nCopies(draft.slots().size(), null));
    }

    public Result {
      issues = List.copyOf(issues);
      targets = Collections.unmodifiableList(new ArrayList<>(targets));
    }
  }

  public record Match(String id, double score) {}

  public record SearchResult(long generation, List<Match> matches) {
    public SearchResult {
      matches = List.copyOf(matches);
    }
  }

  public record Inspection(long generation, Entry entry) {}
}

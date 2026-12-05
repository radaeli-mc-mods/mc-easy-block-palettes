package com.radaeli.easyblockpalettes.domain;

import static com.radaeli.easyblockpalettes.domain.Palette.*;

import java.util.*;

public final class PaletteEngine {
  private PaletteEngine() {}

  /** Smallest share of a texture that counts as a color the block "contains". */
  static final double RELEVANT = .12;

  public static double colorScore(Profile p, int rgb) {
    return colorScore(p, rgb, Priority.BALANCED);
  }

  public static double colorScore(Profile p, int rgb, Priority priority) {
    return colorScore(p, Colors.lab(rgb), priority);
  }

  private static double colorScore(Profile p, Colors.Lab target, Priority priority) {
    return switch (priority) {
      case BALANCED -> {
        double total = 0, mass = 0;
        for (var c : p.colors()) {
          double d = Colors.distance(target, c.lab());
          total += c.weight() * d;
          if (d < .10) mass += c.weight();
        }
        yield total + .12 * (1 - mass);
      }
      case PREDOMINANT -> {
        var dominant = p.colors().getFirst();
        yield Colors.distance(target, dominant.lab()) + .12 * (1 - dominant.weight());
      }
      // Coverage only breaks near-ties: a clear accent beats a vague match of the whole texture.
      case CONTAINS ->
          relevant(p).stream()
              .mapToDouble(c -> Colors.distance(target, c.lab()) + .04 * (1 - c.weight()))
              .min()
              .orElseThrow();
    };
  }

  /** Colors covering at least {@link #RELEVANT} of the texture; never empty. */
  static List<Swatch> relevant(Profile p) {
    var result = p.colors().stream().filter(c -> c.weight() >= RELEVANT).toList();
    return result.isEmpty() ? List.of(p.colors().getFirst()) : result;
  }

  public static double profileScore(Profile a, Profile b) {
    return (directed(a, b) + directed(b, a)) / 2;
  }

  private static double directed(Profile a, Profile b) {
    double score = 0;
    for (var c : a.colors()) {
      double nearest = Double.POSITIVE_INFINITY;
      for (var d : b.colors())
        nearest =
            Math.min(
                nearest,
                Colors.distance(c.lab(), d.lab()) + .08 * Math.max(0, c.weight() - d.weight()));
      score += c.weight() * nearest;
    }
    return score;
  }

  public static List<Match> search(
      Snapshot snapshot, Filters filters, Integer color, String similar, int limit) {
    return search(snapshot, filters, color, similar, limit, Priority.BALANCED);
  }

  public static List<Match> search(
      Snapshot snapshot,
      Filters filters,
      Integer color,
      String similar,
      int limit,
      Priority priority) {
    Profile reference =
        similar == null
            ? null
            : Optional.ofNullable(snapshot.catalog().get(similar)).map(Entry::profile).orElse(null);
    var target = color == null ? null : Colors.lab(color);
    return snapshot.profiles().stream()
        .filter(p -> filters.accepts(snapshot.catalog().get(p.id())))
        .map(
            p ->
                new Match(
                    p.id(),
                    reference != null
                        ? profileScore(reference, p)
                        : target != null ? colorScore(p, target, priority) : 0))
        .sorted(Comparator.comparingDouble(Match::score).thenComparing(Match::id))
        .limit(Math.max(0, limit))
        .toList();
  }

  private record Target(Profile profile, Colors.Lab color) {}

  private static double targetScore(Profile profile, List<Target> targets, Priority priority) {
    double sum = 0;
    for (var target : targets)
      sum +=
          target.profile() == null
              ? colorScore(profile, target.color(), priority)
              : profileScore(target.profile(), profile);
    return sum / targets.size();
  }

  /**
   * A block anchors the harmony on its dominant color, except in free "contains" mode, where any
   * relevant color of it may lead.
   */
  private static int anchorColor(Profile profile, Draft draft, Random random) {
    if (draft.priority() != Priority.CONTAINS || draft.variation().amplitude() <= 0)
      return profile.dominant();
    var options = relevant(profile);
    return options.get(random.nextInt(options.size())).rgb();
  }

  public static Result generate(Snapshot snapshot, Request request) {
    var draft = request.draft();
    var errors = new ArrayList<Issue>();
    var used = new HashSet<String>();
    for (int i = 0; i < draft.slots().size(); i++) {
      var s = draft.slots().get(i);
      if (s.block() != null) {
        var e = snapshot.catalog().get(s.block());
        if (e == null || !e.eligible())
          errors.add(new Issue(Issue.Code.UNAVAILABLE_REFERENCE, i + 1, s.block()));
        if ((s.lock() == Lock.BLOCK || request.targetSlot() >= 0 && request.targetSlot() != i)
            && !used.add(s.block()))
          errors.add(new Issue(Issue.Code.DUPLICATE_BLOCK, 0, s.block()));
      }
    }
    if (!errors.isEmpty()) return new Result(snapshot.generation(), draft, errors, true);
    var candidates =
        snapshot.profiles().stream()
            .filter(p -> draft.filters().accepts(snapshot.catalog().get(p.id())))
            .toList();
    boolean needsCandidates =
        java.util.stream.IntStream.range(0, draft.slots().size())
            .anyMatch(
                i ->
                    draft.slots().get(i).lock() != Lock.BLOCK
                        && (request.targetSlot() < 0 || request.targetSlot() == i));
    if (!needsCandidates) return new Result(snapshot.generation(), draft, List.of(), false);
    if (candidates.isEmpty())
      return new Result(
          snapshot.generation(),
          draft,
          List.of(new Issue(Issue.Code.NO_CANDIDATES, 0, null)),
          true);
    var random = new Random(request.seed());
    // Locked colors, locked blocks and slots preserved by an individual regeneration.
    var claims = new LinkedHashMap<Integer, Integer>();
    var references = new ArrayList<Profile>();
    for (int i = 0; i < draft.slots().size(); i++) {
      var slot = draft.slots().get(i);
      if (slot.lock() == Lock.COLOR) claims.put(i, slot.color());
      else if (slot.block() != null
          && (slot.lock() == Lock.BLOCK
              || request.targetSlot() >= 0 && request.targetSlot() != i)) {
        var profile = snapshot.catalog().get(slot.block()).profile();
        claims.put(i, anchorColor(profile, draft, random));
        references.add(profile);
      }
    }
    // The first reference is the harmony base; without one, a random candidate is.
    int base;
    if (claims.isEmpty()) {
      var profile = candidates.get(random.nextInt(candidates.size()));
      base = anchorColor(profile, draft, random);
      references.add(profile);
    } else base = claims.firstEntry().getValue();
    var output = new ArrayList<>(draft.slots());
    double amplitude = draft.variation().amplitude();
    int[] assigned = Harmonies.assign(Harmonies.plan(base, draft.harmony(), output.size()), claims);
    var aimed = new ArrayList<Integer>(Collections.nCopies(output.size(), null));
    for (int i = 0; i < output.size(); i++) {
      Slot slot = output.get(i);
      if (slot.lock() == Lock.BLOCK || request.targetSlot() >= 0 && request.targetSlot() != i)
        continue;
      var targets = new ArrayList<Target>();
      long drift = request.seed() ^ (i + 1) * 0x9E3779B97F4A7C15L;
      int color =
          slot.lock() == Lock.COLOR ? slot.color() : Harmonies.vary(assigned[i], amplitude, drift);
      aimed.set(i, color);
      // Similar compares whole textures with every reference block; the others aim at one color.
      if (slot.lock() != Lock.COLOR && draft.harmony() == Harmony.SIMILAR && !references.isEmpty())
        for (var reference : references) targets.add(new Target(reference, null));
      else targets.add(new Target(null, Colors.lab(color)));
      // Free mode varies among near-best candidates; strict always takes the best. The full
      // profile still determines quality.
      var ranked =
          candidates.stream()
              .filter(p -> !used.contains(p.id()))
              .map(p -> new Match(p.id(), targetScore(p, targets, draft.priority())))
              .sorted(Comparator.comparingDouble(Match::score).thenComparing(Match::id))
              .toList();
      if (ranked.isEmpty()) {
        output.set(i, new Slot(null, slot.lock(), slot.color()));
        errors.add(new Issue(Issue.Code.INSUFFICIENT_CANDIDATES, i + 1, null));
        continue;
      }
      double cutoff = ranked.getFirst().score() + .018;
      int pool = 0;
      while (pool < Math.min(amplitude > 0 ? 6 : 1, ranked.size())
          && ranked.get(pool).score() <= cutoff) pool++;
      String chosen = ranked.get(random.nextInt(pool)).id();
      used.add(chosen);
      output.set(i, new Slot(chosen, slot.lock(), slot.color()));
    }
    return new Result(
        snapshot.generation(), draft.withSlots(output), errors, !errors.isEmpty(), aimed);
  }
}

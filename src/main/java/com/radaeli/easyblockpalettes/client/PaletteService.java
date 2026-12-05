package com.radaeli.easyblockpalettes.client;

import static com.radaeli.easyblockpalettes.domain.Palette.*;

import com.radaeli.easyblockpalettes.domain.*;
import com.radaeli.easyblockpalettes.storage.JsonStore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generation-based client service. All rendering access is tick-batched; workers receive value
 * data.
 */
public final class PaletteService {
  /** Draft, index cache and diagnostics. Kept out of config/, which modpacks redistribute. */
  public static final String DATA_DIRECTORY = "easy_block_palettes";

  public static final PaletteService INSTANCE = new PaletteService();
  private static final Logger LOG = LoggerFactory.getLogger("easy_block_palettes");

  public enum State {
    WAITING,
    FINGERPRINT,
    EXTRACTING,
    QUANTIZING,
    READY,
    FAILED
  }

  public record Status(
      State state, long generation, int complete, int total, Component detail, boolean warm) {}

  private static Component detail(String key, Object... args) {
    return Component.translatable("easy_block_palettes.status." + key, args);
  }

  private final ExecutorService worker =
      Executors.newSingleThreadExecutor(
          r -> {
            var t = new Thread(r, "ebp-index");
            t.setDaemon(true);
            return t;
          });
  private final AtomicLong generation = new AtomicLong();
  private final JsonStore store = new JsonStore(FMLPaths.GAMEDIR.get().resolve(DATA_DIRECTORY));
  private volatile Snapshot snapshot;
  private volatile Status status = new Status(State.WAITING, 0, 0, 0, detail("waiting"), false);
  private volatile boolean pending;
  private volatile boolean baked;
  private Draft draft = Optional.ofNullable(store.loadDraft()).orElseGet(Draft::initial);
  private List<String> ids = List.of();
  private int cursor, completed;
  private ModelProbe probe;
  private final Map<String, Entry> entries = new TreeMap<>();
  private String fingerprint = "";
  private long started;
  private final Map<String, Double> timings = new ConcurrentHashMap<>();
  private final ArrayDeque<Double> queryTimes = new ArrayDeque<>();
  private final ArrayDeque<Double> indexFrames = new ArrayDeque<>();
  private long lastFrame;

  public synchronized void frame() {
    long now = System.nanoTime();
    if (lastFrame != 0 && status.state() == State.EXTRACTING) {
      indexFrames.addLast((now - lastFrame) / 1e6);
      if (indexFrames.size() > 512) indexFrames.removeFirst();
    }
    lastFrame = now;
  }

  private String lastError = "";
  private boolean force;

  private record PendingProbe(String id, Map<Integer, Double> samples, long tick) {}

  private final ArrayDeque<PendingProbe> probes = new ArrayDeque<>();
  private long ticks;

  private PaletteService() {}

  public synchronized long invalidate() {
    long next = generation.incrementAndGet();
    snapshot = null;
    pending = false;
    baked = false;
    status = new Status(State.WAITING, next, 0, 0, detail("reloading"), false);
    return next;
  }

  public void baked() {
    baked = true;
  }

  public void applied(long token) {
    if (token == generation.get()) pending = true;
  }

  public void rebuild() {
    long token = invalidate();
    force = true;
    baked = true;
    applied(token);
  }

  public Status status() {
    return status;
  }

  public Snapshot snapshot() {
    var value = snapshot;
    return value != null && value.generation() == generation.get() && status.state() == State.READY
        ? value
        : null;
  }

  public Draft draft() {
    return draft;
  }

  public void setDraft(Draft value) {
    draft = value;
    worker.execute(
        () -> {
          try {
            store.saveDraft(value);
          } catch (Exception e) {
            LOG.warn("Cannot save palette draft", e);
          }
        });
  }

  public boolean current(long token) {
    return generation.get() == token && status.state() == State.READY;
  }

  public void tick() {
    var mc = Minecraft.getInstance();
    if (pending && baked && mc.getOverlay() == null) {
      pending = false;
      begin();
    }
    if (status.state() != State.EXTRACTING) return;
    long tickStart = System.nanoTime(), token = generation.get(), deadline = tickStart + 3_000_000;
    ticks++;
    // Repeat each item on a later tick; reject temporal model/tint changes.
    while (!probes.isEmpty() && probes.getFirst().tick < ticks && System.nanoTime() < deadline) {
      var p = probes.removeFirst();
      try {
        var samples = probe.inspect(p.id);
        if (!samples.equals(p.samples)) throw new IllegalArgumentException("UNSTABLE_VISUAL");
        quantize(token, p.id, samples);
      } catch (Exception e) {
        exclude(token, p.id, e);
      }
    }
    while (cursor < ids.size() && probes.size() < 16 && System.nanoTime() < deadline) {
      String id = ids.get(cursor++);
      try {
        probes.addLast(new PendingProbe(id, probe.inspect(id), ticks));
      } catch (Exception e) {
        exclude(token, id, e);
      }
    }
    timings.merge("maxExtractionTickMs", (System.nanoTime() - tickStart) / 1e6, Math::max);
    if (cursor == ids.size() && probes.isEmpty()) {
      status =
          new Status(State.QUANTIZING, token, completed, ids.size(), detail("finishing"), false);
      finishIfReady(token);
    } else
      status =
          new Status(State.EXTRACTING, token, completed, ids.size(), detail("analyzing"), false);
  }

  private void begin() {
    long token = generation.get();
    started = System.nanoTime();
    entries.clear();
    cursor = completed = 0;
    probes.clear();
    probe = new ModelProbe();
    timings.clear();
    indexFrames.clear();
    lastError = "";
    ids = BuiltInRegistries.BLOCK.keySet().stream().map(Object::toString).sorted().toList();
    var idSet = Set.copyOf(ids);
    ResourceManager resources = Minecraft.getInstance().getResourceManager();
    String mods =
        ModList.get().getMods().stream()
            .map(m -> m.getModId() + "=" + m.getVersion())
            .sorted()
            .reduce("", (a, b) -> a + "\n" + b);
    String header =
        "ebp:3;classifier:forms-v2;mc:1.21.1;nf:21.1.236;quantizer:oklab-k5-24;sampler:barycentric32;ranking:all-anchors-v1;confidence:source-and-resolved-overrides-2-ticks-vertex-alpha\n"
            + mods
            + "\n"
            + String.join("\n", ids);
    boolean skipCache = force;
    force = false;
    status = new Status(State.FINGERPRINT, token, 0, ids.size(), detail("checking"), false);
    worker.execute(
        () -> {
          try {
            long time = System.nanoTime();
            String hash = fingerprint(resources, header, token);
            if (token != generation.get()) return;
            var cached = skipCache ? Optional.<Snapshot>empty() : store.load(hash, token, idSet);
            timings.put("fingerprintAndCacheMs", (System.nanoTime() - time) / 1e6);
            Minecraft.getInstance()
                .execute(
                    () -> {
                      if (token != generation.get()) return;
                      fingerprint = hash;
                      if (cached.isPresent()) publish(token, cached.get(), true);
                      else
                        status =
                            new Status(
                                State.EXTRACTING, token, 0, ids.size(), detail("building"), false);
                    });
          } catch (CancellationException ignored) {
          } catch (Exception error) {
            fail(token, error);
          }
        });
  }

  private String fingerprint(ResourceManager resources, String header, long token)
      throws Exception {
    var digest = MessageDigest.getInstance("SHA-256");
    update(digest, header);
    resources.listPacks().forEach(pack -> update(digest, "PACK:" + pack.packId()));
    var stacks =
        new TreeMap<
            net.minecraft.resources.ResourceLocation,
            List<net.minecraft.server.packs.resources.Resource>>();
    for (String directory : List.of("textures", "models", "blockstates", "atlases"))
      stacks.putAll(resources.listResourceStacks(directory, id -> true));
    byte[] buffer = new byte[65536];
    for (var entry : stacks.entrySet()) {
      if (token != generation.get()) throw new CancellationException();
      update(digest, entry.getKey().toString());
      for (var resource : entry.getValue()) {
        update(digest, resource.sourcePackId());
        try (var input = resource.open()) {
          int count;
          while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        update(digest, "END");
      }
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static void update(MessageDigest digest, String value) {
    digest.update(value.getBytes(StandardCharsets.UTF_8));
    digest.update((byte) 0);
  }

  private void quantize(long token, String id, Map<Integer, Double> samples) {
    var evidence = probe.evidence(id);
    worker.execute(
        () -> {
          if (token != generation.get()) return;
          Entry result;
          try {
            result = new Entry(id, new Profile(id, Quantizer.quantize(samples)), null, evidence);
          } catch (Exception e) {
            result = new Entry(id, null, "QUANTIZATION: " + e.getMessage(), evidence);
          }
          Entry entry = result;
          Minecraft.getInstance().execute(() -> accept(token, entry));
        });
  }

  private void exclude(long token, String id, Exception e) {
    accept(
        token,
        new Entry(
            id,
            null,
            e instanceof IllegalArgumentException
                ? e.getMessage()
                : "PROBE_FAILURE: " + e.getClass().getSimpleName(),
            probe.evidence(id)));
    LOG.debug("Excluded {}", id, e);
  }

  private void accept(long token, Entry entry) {
    if (token != generation.get()) return;
    var block =
        BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(entry.id()));
    var classification = BlockClassifier.classify(block);
    var evidence = new TreeMap<>(entry.evidence());
    evidence.put("blockTypeReason", classification.reason());
    entries.put(
        entry.id(),
        new Entry(entry.id(), entry.profile(), entry.exclusion(), evidence, classification.type()));
    completed = entries.size();
    finishIfReady(token);
  }

  private void finishIfReady(long token) {
    if (status.state() != State.QUANTIZING || completed != ids.size() || token != generation.get())
      return;
    var built = new Snapshot(token, fingerprint, entries);
    var regions = probe.regions();
    timings.put("spriteReuse", (double) probe.spriteHits());
    timings.put("indexTotalMs", (System.nanoTime() - started) / 1e6);
    publish(token, built, false);
    worker.execute(
        () -> {
          if (token != generation.get()) return;
          try {
            store.save(built, regions);
          } catch (Exception e) {
            LOG.warn("Cannot save palette cache", e);
          }
        });
  }

  private synchronized void publish(long token, Snapshot value, boolean warm) {
    if (token != generation.get()) return;
    snapshot = value;
    probe = null;
    status =
        new Status(
            State.READY,
            token,
            value.catalog().size(),
            value.catalog().size(),
            detail("ready", value.profiles().size()),
            warm);
    LOG.info(
        "Palette index ready: {} entries, {} eligible, warm={}",
        value.catalog().size(),
        value.profiles().size(),
        warm);
  }

  private void fail(long token, Exception error) {
    if (token != generation.get()) return;
    lastError = error.toString();
    status = new Status(State.FAILED, token, 0, 0, detail("failed", lastError), false);
    LOG.error("Palette index failed", error);
  }

  public Entry inspect(String id) {
    var value = snapshot();
    return value == null ? null : value.catalog().get(id);
  }

  public Inspection inspectResult(String id) {
    var value = snapshot();
    return new Inspection(
        value == null ? generation.get() : value.generation(),
        value == null ? null : value.catalog().get(id));
  }

  public CompletableFuture<Result> generate(Request request) {
    Snapshot captured = snapshot;
    if (captured == null)
      return CompletableFuture.failedFuture(new IllegalStateException("Index not ready"));
    return CompletableFuture.supplyAsync(
        () -> {
          if (!current(captured.generation())) throw new CancellationException();
          long t = System.nanoTime();
          var result = PaletteEngine.generate(captured, request);
          recordQuery(t);
          if (!current(captured.generation())) throw new CancellationException();
          return result;
        },
        worker);
  }

  public CompletableFuture<SearchResult> search(
      Filters filters, Integer color, String similar, int limit, Priority priority) {
    Snapshot captured = snapshot();
    if (captured == null)
      return CompletableFuture.failedFuture(new IllegalStateException("Index not ready"));
    return CompletableFuture.supplyAsync(
        () -> {
          long t = System.nanoTime();
          if (!current(captured.generation())) throw new CancellationException();
          var result = PaletteEngine.search(captured, filters, color, similar, limit, priority);
          recordQuery(t);
          if (!current(captured.generation())) throw new CancellationException();
          return new SearchResult(captured.generation(), result);
        },
        worker);
  }

  private synchronized void recordQuery(long started) {
    queryTimes.addLast((System.nanoTime() - started) / 1e6);
    if (queryTimes.size() > 256) queryTimes.removeFirst();
  }

  public synchronized Map<String, Object> diagnostics() {
    var value = snapshot;
    var data = new LinkedHashMap<String, Object>();
    data.put(
        "status",
        Map.of(
            "state", status.state(),
            "generation", status.generation(),
            "complete", status.complete(),
            "total", status.total(),
            "detail", status.detail().getString(),
            "warm", status.warm()));
    data.put("fingerprint", value == null ? fingerprint : value.fingerprint());
    data.put("timings", Map.copyOf(timings));
    data.put("error", lastError);
    data.put(
        "heapUsedBytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
    var frames = indexFrames.stream().sorted().toList();
    data.put(
        "indexFrameP95Ms",
        frames.isEmpty()
            ? 0
            : frames.get(Math.min(frames.size() - 1, (int) Math.ceil(frames.size() * .95) - 1)));
    data.put("indexFrameMaxMs", frames.isEmpty() ? 0 : frames.getLast());
    var times = queryTimes.stream().sorted().toList();
    data.put(
        "queryP95Ms",
        times.isEmpty()
            ? 0
            : times.get(Math.min(times.size() - 1, (int) Math.ceil(times.size() * .95) - 1)));
    if (value != null) {
      data.put("catalog", value.catalog());
      data.put(
          "exclusions",
          value.catalog().values().stream()
              .filter(e -> !e.eligible())
              .collect(
                  java.util.stream.Collectors.groupingBy(
                      Entry::exclusion, TreeMap::new, java.util.stream.Collectors.counting())));
    }
    return data;
  }

  public CompletableFuture<String> export() {
    var data = diagnostics();
    return CompletableFuture.supplyAsync(
        () -> {
          try {
            store.export("diagnostics.json", data);
            return store.directory().resolve("diagnostics.json").toString();
          } catch (Exception e) {
            throw new CompletionException(e);
          }
        },
        worker);
  }
}

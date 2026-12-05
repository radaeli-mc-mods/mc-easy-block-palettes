package com.radaeli.easyblockpalettes.validation;

import static com.radaeli.easyblockpalettes.domain.Palette.*;

import com.radaeli.easyblockpalettes.client.*;
import com.radaeli.easyblockpalettes.domain.PaletteEngine;
import com.radaeli.easyblockpalettes.storage.JsonStore;
import com.radaeli.ruilib.ui.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.*;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.lwjgl.glfw.GLFW;

/** Real grid, input and structural classification acceptance, excluded from normal builds. */
@EventBusSubscriber(modid = "easy_block_palettes", value = Dist.CLIENT)
public final class GridValidation {
  private static final PaletteService service = PaletteService.INSTANCE;
  private static final List<String> checks = new ArrayList<>();
  private static int stage, ticks;
  private static long start = System.nanoTime();
  private static Draft before;
  private static ScrollView staleResults;
  private static boolean finished;

  private static Path output() {
    return Minecraft.getInstance().gameDirectory.toPath().resolve("grid-validation");
  }

  private static void check(boolean value, String name) {
    if (!value) throw new AssertionError(name);
    checks.add(name);
  }

  private static List<UiComponent> nodes(UiComponent root) {
    var list = new ArrayList<UiComponent>();
    root.visitComponents(list::add);
    return list;
  }

  private static <T> T node(UiComponent root, Class<T> type, int skip) {
    return nodes(root).stream()
        .filter(type::isInstance)
        .map(type::cast)
        .skip(skip)
        .findFirst()
        .orElseThrow(() -> new AssertionError("Missing " + type));
  }

  private static Button button(UiComponent root, String label) {
    return nodes(root).stream()
        .filter(c -> c instanceof Button b && b.label().getString().equals(label))
        .map(c -> (Button) c)
        .findFirst()
        .orElseThrow(() -> new AssertionError("Missing button " + label));
  }

  private static void click(UiScreen screen, UiComponent target) {
    var b = target.bounds();
    screen.mouseClicked(b.centerX(), b.centerY(), 0);
    screen.mouseReleased(b.centerX(), b.centerY(), 0);
  }

  private static void select(UiScreen screen, int index) {
    var b = node(screen.root(), SelectableCard.class, index).bounds();
    screen.mouseClicked(b.x() + 2, b.y() + 2, 0);
    screen.mouseReleased(b.x() + 2, b.y() + 2, 0);
  }

  private static void mode(UiScreen screen, int index) {
    var target =
        node(screen.modal() == null ? screen.root() : screen.modal(), SegmentedControl.class, 0);
    var b = target.bounds();
    double x = b.x() + b.width() * (index + .5) / 3;
    screen.mouseClicked(x, b.centerY(), 0);
    screen.mouseReleased(x, b.centerY(), 0);
  }

  private static void capture(String name) throws Exception {
    try (var image = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
      image.writeToFile(output().resolve(name + ".png"));
    }
  }

  private static long swatches(UiScreen screen, int card) {
    return nodes(node(screen.root(), SelectableCard.class, card)).stream()
        .filter(c -> c instanceof ColorSwatch)
        .count();
  }

  private static int profileSize(int slot) {
    return service.inspect(service.draft().slots().get(slot).block()).profile().colors().size();
  }

  private static void next(int value) {
    stage = value;
    ticks = 0;
  }

  private static void screen(Draft draft) {
    service.setDraft(draft);
    Minecraft.getInstance().setScreen(new PaletteScreen());
  }

  private static void classification() {
    Map<String, BlockType> expected = new LinkedHashMap<>();
    expected.put("stone", BlockType.FULL_BLOCK);
    expected.put("glass", BlockType.FULL_BLOCK);
    expected.put("mud", BlockType.FULL_BLOCK);
    expected.put("soul_sand", BlockType.FULL_BLOCK);
    expected.put("tall_grass", BlockType.OTHER);
    expected.put("kelp", BlockType.OTHER);
    expected.put("oak_slab", BlockType.SLAB);
    expected.put("oak_stairs", BlockType.STAIRS);
    expected.put("oak_fence", BlockType.FENCE);
    expected.put("oak_fence_gate", BlockType.FENCE_GATE);
    expected.put("cobblestone_wall", BlockType.WALL);
    expected.put("oak_door", BlockType.DOOR);
    expected.put("oak_trapdoor", BlockType.TRAPDOOR);
    expected.put("glass_pane", BlockType.PANE);
    expected.put("iron_bars", BlockType.PANE);
    expected.put("dandelion", BlockType.OTHER);
    for (var e : expected.entrySet())
      check(
          service.inspect("minecraft:" + e.getKey()).type() == e.getValue(),
          "vanilla type " + e.getKey());
    check(
        BlockClassifier.classify(null).type() == BlockType.OTHER,
        "classification failure falls back to other");
    check(
        BlockClassifier.classify(null).reason().contains("failure"),
        "classification failure has diagnostic");
    if (Boolean.getBoolean("ebp.validation.corpus")) {
      for (String namespace : List.of("create", "chipped", "rechiseled")) {
        var entries =
            service.snapshot().catalog().values().stream()
                .filter(e -> e.id().startsWith(namespace + ":"))
                .toList();
        check(!entries.isEmpty(), "type catalog includes " + namespace);
        check(
            entries.stream()
                .allMatch(e -> e.type() != null && e.evidence().containsKey("blockTypeReason")),
            "all " + namespace + " entries have structural diagnostic");
      }
      var subclass =
          service.snapshot().catalog().values().stream()
              .filter(e -> !e.id().startsWith("minecraft:") && e.type() == BlockType.STAIRS)
              .findFirst()
              .orElseThrow();
      var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(subclass.id()));
      check(
          block instanceof StairBlock && block.getClass() != StairBlock.class,
          "mod stair subclass recognized: " + subclass.id());
      check(
          service.snapshot().catalog().values().stream()
              .anyMatch(e -> e.id().startsWith("create:") && e.type() == BlockType.OTHER),
          "custom Create shapes fall back to other");
    }
  }

  @SubscribeEvent
  public static void tick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
    if (!Boolean.getBoolean("ebp.validation.grid") || finished) return;
    try {
      var mc = Minecraft.getInstance();
      Files.createDirectories(output());
      if ((System.nanoTime() - start) / 1e9 > 600)
        throw new AssertionError("Grid timeout stage " + stage);
      if (stage == 0) {
        if (service.snapshot() == null || mc.getOverlay() != null) return;
        Files.deleteIfExists(output().resolve("failure.txt"));
        Files.deleteIfExists(output().resolve("results.json"));
        classification();
        mc.options.guiScale().set(2);
        GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1600, 1000);
        mc.resizeDisplay();
        screen(Draft.initial());
        next(1);
        return;
      }
      if (++ticks < 10) return;
      var ui = mc.screen instanceof PaletteScreen p ? p : null;
      switch (stage) {
        case 1 -> {
          check(
              nodes(ui.root()).stream().filter(c -> c instanceof SelectableCard).count() == 5,
              "five cards initially");
          var a = node(ui.root(), SelectableCard.class, 0).bounds();
          var b = node(ui.root(), SelectableCard.class, 3).bounds();
          check(
              a.width() >= 144 && b.y() > a.y(),
              "five slots form three-column grid with minimum width");
          capture("grid-empty");
          before = service.draft();
          mode(ui, 1);
          check(before.equals(service.draft()), "empty slot disables block mode");
          mode(ui, 2);
          check(
              ui.modal() != null
                  && nodes(ui.modal()).stream().anyMatch(c -> c instanceof ColorPicker),
              "color mode on empty slot opens picker");
          next(101);
        }
        case 101 -> {
          click(ui, button(ui.modal(), "Cancel"));
          next(102);
        }
        case 102 -> {
          check(before.equals(service.draft()), "empty slot picker cancel preserves draft");
          check(
              node(ui.root(), SegmentedControl.class, 0).value() == Lock.NONE,
              "cancel restores the free segment");
          click(ui, button(ui.root(), "Generate"));
          next(2);
        }
        case 2 -> {
          if (service.draft().slots().stream().anyMatch(s -> s.block() == null)) return;
          check(
              service.draft().slots().stream()
                  .allMatch(s -> service.inspect(s.block()).type() == BlockType.FULL_BLOCK),
              "default generation only full blocks");
          capture("grid-five");
          before = service.draft();
          select(ui, 1);
          check(before.equals(service.draft()), "card selection leaves draft unchanged");
          next(3);
        }
        case 3 -> {
          mode(ui, 0);
          ui.keyPressed(GLFW.GLFW_KEY_RIGHT, 0, 0);
          check(
              node(ui.root(), SegmentedControl.class, 0).isFocused(),
              "segmented focus survives panel rebuild");
          ui.keyPressed(GLFW.GLFW_KEY_RIGHT, 0, 0);
          check(
              service.draft().slots().get(1).lock() == Lock.COLOR,
              "continued keyboard input reaches replacement mode control");
          ui.keyPressed(GLFW.GLFW_KEY_LEFT, 0, 0);
          check(
              service.draft().slots().get(1).lock() == Lock.BLOCK,
              "explicit block segment locks selected slot");
          check(
              !button(ui.root(), "Regenerate").isEnabled(),
              "locked block disables individual generation");
          var card = node(ui.root(), SelectableCard.class, 1);
          var icon = node(card, IconButton.class, 0);
          click(ui, icon);
          check(
              service.draft().slots().get(1).lock() == Lock.NONE,
              "card padlock releases block without changing position");
          card = node(ui.root(), SelectableCard.class, 1);
          click(ui, node(card, ColorSwatch.class, 0));
          check(service.draft().slots().get(1).lock() == Lock.COLOR, "card swatch locks color");
          next(4);
        }
        case 4 -> {
          capture("grid-color-lock");
          before = service.draft();
          click(ui, button(ui.root(), "Edit color…"));
          next(5);
        }
        case 5 -> {
          capture("grid-color-picker");
          node(ui.modal(), TextField.class, 0).setValue("#123ABC");
          click(ui, button(ui.modal(), "Cancel"));
          check(before.equals(service.draft()), "color cancel preserves full draft");
          next(6);
        }
        case 6 -> {
          click(ui, button(ui.root(), "Edit color…"));
          node(ui.modal(), TextField.class, 0).setValue("#123ABC");
          click(ui, button(ui.modal(), "Apply"));
          check(service.draft().slots().get(1).color() == 0x123abc, "free target color applies");
          check(
              nodes(node(ui.root(), SelectableCard.class, 1)).stream()
                  .anyMatch(c -> c instanceof ColorSwatch chip && chip.rgb() == 0x123abc),
              "card displays custom target color outside profile");
          next(7);
        }
        case 7 -> {
          before = service.draft();
          click(ui, button(ui.root(), "Regenerate"));
          next(8);
        }
        case 8 -> {
          for (int i = 0; i < 5; i++)
            if (i != 1)
              check(
                  before.slots().get(i).equals(service.draft().slots().get(i)),
                  "individual generation preserves other slot " + i);
          check(
              service.draft().slots().get(1).color() == 0x123abc,
              "individual generation preserves target color");
          before = service.draft();
          click(ui, button(ui.root(), "Filters"));
          next(9);
        }
        case 9 -> {
          // Feedback from earlier steps must expire so the gallery capture stays clean.
          if (ui.toastHost().size() > 0) return;
          capture("grid-filters");
          click(ui, button(ui.modal(), "None"));
          check(
              nodes(ui.modal()).stream()
                  .filter(c -> c instanceof Toggle)
                  .noneMatch(c -> ((Toggle) c).isSelected()),
              "none preset clears every type");
          click(ui, button(ui.modal(), "Slabs + stairs"));
          click(ui, button(ui.modal(), "Fences + gates + walls"));
          check(
              nodes(ui.modal()).stream()
                      .filter(c -> c instanceof Toggle t && t.isSelected())
                      .count()
                  == 5,
              "group shortcuts are additive");
          // The bottom action row is in a scrolling viewport; move it into view before native
          // input.
          var outer = node(ui.modal(), ScrollView.class, 0);
          outer.setScrollOffset(outer.maxScrollOffset());
          next(10);
        }
        case 10 -> {
          click(ui, button(ui.modal(), "Cancel"));
          check(before.equals(service.draft()), "filter cancel is transactional");
          next(11);
        }
        case 11 -> {
          click(ui, button(ui.root(), "Filters"));
          click(ui, button(ui.modal(), "None"));
          node(ui.modal(), ScrollView.class, 0).setScrollOffset(10000);
          next(12);
        }
        case 12 -> {
          click(ui, button(ui.modal(), "Apply"));
          check(
              service.draft().filters().allowedTypes().isEmpty(),
              "empty type selection commits as none");
          before = service.draft();
          next(13);
        }
        case 13 -> {
          click(ui, button(ui.root(), "Generate"));
          next(14);
        }
        case 14 -> {
          check(before.equals(service.draft()), "no candidates does not replace existing palette");
          var d =
              new Draft(
                  List.of(new Slot("minecraft:oak_stairs", Lock.BLOCK, null), Slot.empty()),
                  Harmony.SIMILAR,
                  Filters.initial());
          screen(d);
          next(141);
        }
        case 141 -> {
          click(ui, button(ui.root(), "Generate"));
          next(15);
        }
        case 15 -> {
          if (service.draft().slots().get(1).block() == null) return;
          check(
              service.draft().slots().getFirst().block().equals("minecraft:oak_stairs"),
              "excluded stair remains a locked anchor");
          check(
              service.inspect(service.draft().slots().get(1).block()).type()
                  == BlockType.FULL_BLOCK,
              "new candidate respects type restriction beside anchor");
          capture("grid-two-anchor");
          var generated =
              PaletteEngine.generate(
                      service.snapshot(),
                      new Request(
                          new Draft(
                              Draft.initial().resize(8).slots(), Harmony.ANALOGOUS, Filters.all()),
                          51,
                          -1))
                  .draft();
          screen(generated);
          next(16);
        }
        case 16 -> {
          capture("grid-eight");
          mc.options.guiScale().set(3);
          mc.resizeDisplay();
          next(17);
        }
        case 17 -> {
          check(
              nodes(ui.root()).stream().filter(c -> c instanceof SelectableCard).count() == 8,
              "eight cards survive GUI scale change");
          check(
              node(ui.root(), SelectableCard.class, 0).bounds().width() >= 144,
              "narrow grid retains minimum cell width");
          before = service.draft();
          select(ui, 0);
          check(ui.modal() != null, "narrow card opens editor modal");
          check(before.equals(service.draft()), "narrow selection leaves content unchanged");
          next(18);
        }
        case 18 -> {
          capture("grid-narrow-editor");
          mode(ui, 1);
          check(
              service.draft().slots().getFirst().lock() == Lock.BLOCK,
              "narrow editor supports lock mode");
          next(19);
        }
        case 19 -> {
          var fields = nodes(ui.modal());
          click(ui, button(ui.modal(), "Edit color…"));
          next(20);
        }
        case 20 -> {
          capture("grid-narrow-picker");
          click(ui, button(ui.modal(), "Cancel"));
          next(21);
        }
        case 21 -> {
          check(
              ui.modal() != null
                  && nodes(ui.modal()).stream().anyMatch(c -> c instanceof SegmentedControl),
              "cancel returns to narrow editor");
          next(22);
        }
        case 22 -> {
          mc.options.guiScale().set(2);
          GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 2000, 1000);
          mc.resizeDisplay();
          next(23);
        }
        case 23 -> {
          check(ui.modal() == null, "resizing wide replaces editor modal with side panel");
          var a = node(ui.root(), SelectableCard.class, 0).bounds();
          var d = node(ui.root(), SelectableCard.class, 3).bounds();
          check(a.y() == d.y(), "large grid uses four columns for eight slots");
          capture("grid-eight-wide");
          var workerField = PaletteService.class.getDeclaredField("worker");
          workerField.setAccessible(true);
          var worker = (java.util.concurrent.ExecutorService) workerField.get(service);
          var gate = new java.util.concurrent.CompletableFuture<Void>();
          worker.execute(() -> gate.join());
          staleResults = node(ui.root(), ScrollView.class, 2);
          click(ui, button(ui.root(), "Show alternatives"));
          select(ui, 2);
          gate.complete(null);
          next(24);
        }
        case 24 -> {
          check(
              staleResults.children().stream().noneMatch(c -> c instanceof ItemCard),
              "queued alternatives cannot populate previous selected slot");
          service.export().join();
          var saved =
              new JsonStore(mc.gameDirectory.toPath().resolve(PaletteService.DATA_DIRECTORY))
                  .loadDraft();
          check(saved.equals(service.draft()), "grid draft persists exactly");
          before =
              new Draft(
                      Draft.initial().slots(),
                      Harmony.COMPLEMENTARY,
                      Filters.initial(),
                      Variation.STRICT,
                      Priority.PREDOMINANT)
                  .withSlot(0, new Slot(null, Lock.COLOR, 0xb03a2e));
          screen(before);
          next(25);
        }
        case 25 -> {
          check(
              nodes(ui.root()).stream().filter(c -> c instanceof Select<?>).count() == 3,
              "harmony, variation and priority selects are shown");
          click(ui, button(ui.root(), "Generate"));
          next(26);
        }
        case 26 -> {
          if (service.draft().slots().stream().anyMatch(s -> s.block() == null)) return;
          for (int i = 1; i < 5; i++)
            check(
                swatches(ui, i) == profileSize(i) + 1,
                "free card " + i + " shows its harmony target");
          check(swatches(ui, 0) == profileSize(0) + 1, "color-locked card shows only its lock");
          capture("harmony-targets");
          before = service.draft();
          click(ui, button(ui.root(), "Generate"));
          next(27);
        }
        case 27 -> {
          check(before.equals(service.draft()), "strict generation repeats with a color lock");
          var card = node(ui.root(), SelectableCard.class, 1);
          var target = node(card, ColorSwatch.class, profileSize(1));
          int rgb = target.rgb();
          click(ui, target);
          check(
              service.draft().slots().get(1).lock() == Lock.COLOR
                  && service.draft().slots().get(1).color() == rgb,
              "target chip locks the harmony color");
          check(swatches(ui, 2) == profileSize(2), "editing the draft clears stale targets");
          service.export().join();
          var saved =
              new JsonStore(mc.gameDirectory.toPath().resolve(PaletteService.DATA_DIRECTORY))
                  .loadDraft();
          check(
              saved.variation() == Variation.STRICT && saved.priority() == Priority.PREDOMINANT,
              "variation and priority persist");
          Files.writeString(
              output().resolve("results.json"),
              JsonStore.GSON.toJson(
                  Map.of("passed", true, "checks", checks, "diagnostics", service.diagnostics())));
          finished = true;
          mc.stop();
        }
      }
    } catch (Throwable e) {
      finished = true;
      try {
        Files.writeString(
            output().resolve("failure.txt"), e + "\n" + Arrays.toString(e.getStackTrace()));
      } catch (Exception ignored) {
      }
      throw new IllegalStateException("Grid validation failed stage " + stage, e);
    }
  }
}

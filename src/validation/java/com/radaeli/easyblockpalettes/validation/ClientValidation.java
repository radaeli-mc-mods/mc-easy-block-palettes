package com.radaeli.easyblockpalettes.validation;

import static com.radaeli.easyblockpalettes.domain.Palette.*;

import com.radaeli.easyblockpalettes.client.*;
import com.radaeli.easyblockpalettes.domain.*;
import com.radaeli.easyblockpalettes.storage.JsonStore;
import com.radaeli.ruilib.ui.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Real-client regression suite, opt-in only with -Pvalidation. No test assets ship in the release
 * JAR.
 */
@EventBusSubscriber(
    modid = "easy_block_palettes",
    value = Dist.CLIENT,
    bus = EventBusSubscriber.Bus.GAME)
public final class ClientValidation {
  private static final List<String> checks = new ArrayList<>();
  private static final PaletteService service = PaletteService.INSTANCE;
  private static int stage, ticks;
  private static long generation;
  private static Draft before;
  private static String oldFingerprint;
  private static List<String> selectedPacks;
  private static java.util.concurrent.CompletableFuture<Result> staleQuery;
  private static boolean finished;
  private static long start = System.nanoTime();

  private static Path output() {
    return Minecraft.getInstance().gameDirectory.toPath().resolve("ebp-validation");
  }

  private static void check(boolean condition, String name) {
    if (!condition) throw new AssertionError(name);
    checks.add(name);
  }

  private static String id(String name) {
    return "easy_block_palettes:fixture_" + name;
  }

  private static List<UiComponent> components(UiComponent root) {
    var result = new ArrayList<UiComponent>();
    root.visitComponents(result::add);
    return result;
  }

  private static Button button(UiComponent root, String label, int index) {
    return components(root).stream()
        .filter(c -> c instanceof Button b && b.label().getString().equals(label))
        .map(c -> (Button) c)
        .skip(index)
        .findFirst()
        .orElseThrow(() -> new AssertionError("Missing button " + label));
  }

  private static boolean hotbarMatches(net.minecraft.world.entity.player.Inventory inventory) {
    var slots = service.draft().slots();
    int taken = 0;
    for (int i = 0; i < slots.size(); i++) {
      if (slots.get(i).block() == null) continue;
      var item =
          BuiltInRegistries.BLOCK
              .get(net.minecraft.resources.ResourceLocation.parse(slots.get(i).block()))
              .asItem();
      if (item == net.minecraft.world.item.Items.AIR) continue;
      var held = inventory.getItem(i);
      if (!held.is(item) || held.getCount() != held.getMaxStackSize()) return false;
      taken++;
    }
    return taken > 0;
  }

  private static void click(UiScreen screen, UiComponent target) {
    var b = target.bounds();
    screen.mouseClicked(b.centerX(), b.centerY(), 0);
    screen.mouseReleased(b.centerX(), b.centerY(), 0);
  }

  private static void capture(String name) throws Exception {
    try (var image = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
      image.writeToFile(output().resolve(name + ".png"));
    }
  }

  private static void pack(String name, int rgb) throws Exception {
    Path root = Minecraft.getInstance().gameDirectory.toPath().resolve("resourcepacks/" + name);
    Files.createDirectories(root.resolve("assets/easy_block_palettes/textures/block"));
    Files.writeString(
        root.resolve("pack.mcmeta"),
        "{\"pack\":{\"pack_format\":34,\"description\":\"EBP validation fixture\"}}");
    var image =
        new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
    for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setRGB(x, y, 0xff000000 | rgb);
    javax.imageio.ImageIO.write(
        image,
        "png",
        root.resolve("assets/easy_block_palettes/textures/block/fixture_red.png").toFile());
  }

  private static void selectPacks(String... added) {
    var mc = Minecraft.getInstance();
    mc.getResourcePackRepository().reload();
    var ids = new ArrayList<>(selectedPacks);
    ids.addAll(List.of(added));
    mc.getResourcePackRepository().setSelected(ids);
    generation = service.status().generation();
    mc.reloadResourcePacks();
    ticks = 0;
  }

  private static boolean reloaded() {
    return service.snapshot() != null && service.status().generation() > generation;
  }

  private static void finish() throws Exception {
    service.export().join();
    var saved =
        new JsonStore(
                Minecraft.getInstance()
                    .gameDirectory
                    .toPath()
                    .resolve(PaletteService.DATA_DIRECTORY))
            .loadDraft();
    check(saved.equals(service.draft()), "persisted draft resumes exactly");
    Files.writeString(
        output().resolve("results.json"),
        JsonStore.GSON.toJson(
            Map.of("passed", true, "checks", checks, "diagnostics", service.diagnostics())));
    finished = true;
    Minecraft.getInstance().stop();
  }

  private static void catalog() {
    var s = service.snapshot();
    check(s.catalog().size() == BuiltInRegistries.BLOCK.size(), "all registry IDs have outcomes");
    for (String block :
        new String[] {
          "minecraft:white_concrete",
          "minecraft:terracotta",
          "minecraft:oak_log",
          "minecraft:oak_planks",
          "minecraft:bricks",
          "minecraft:grass_block",
          "minecraft:oak_leaves",
          "minecraft:redstone_lamp"
        }) check(service.inspect(block).eligible(), "vanilla eligible " + block);
    check(
        service.inspect(id("item_diff")).profile().dominant() == 0xff0000,
        "item appearance overrides placed-block appearance");
    check(
        service.inspect(id("uv_partial")).profile().colors().stream()
            .allMatch(c -> c.rgb() == 0xff0000),
        "unused UV half excluded");
    check(
        service.inspect(id("tinted")).profile().dominant() == 0x44aa66, "actual item tint applied");
    for (String name :
        new String[] {"missing", "animated", "partial_alpha", "overrides", "unstable", "no_item"})
      check(!service.inspect(id(name)).eligible(), "confidence exclusion " + name);
    for (var harmony : Harmony.values()) {
      var times = new ArrayList<Double>();
      for (int i = 0; i < 80; i++) {
        long time = System.nanoTime();
        PaletteEngine.generate(
            s, new Request(new Draft(Draft.initial().slots(), harmony, Filters.all()), i, -1));
        times.add((System.nanoTime() - time) / 1e6);
      }
      Collections.sort(times);
      double p95 = times.get(75);
      check(p95 < 50, "generation " + harmony + " p95 below 50ms (" + p95 + ")");
    }
    for (var priority : Priority.values())
      for (var variation : Variation.values()) {
        var times = new ArrayList<Double>();
        var draft =
            new Draft(
                Draft.initial().resize(8).slots(),
                Harmony.TETRADIC,
                Filters.all(),
                variation,
                priority);
        boolean complete = true;
        for (int i = 0; i < 80; i++) {
          long time = System.nanoTime();
          var result = PaletteEngine.generate(s, new Request(draft, i, -1));
          times.add((System.nanoTime() - time) / 1e6);
          complete &= !result.partial();
        }
        check(complete, "generation " + priority + "/" + variation + " fills 8 slots");
        Collections.sort(times);
        double p95 = times.get(75);
        check(
            p95 < 50, "generation " + priority + "/" + variation + " p95 below 50ms (" + p95 + ")");
      }
    var times = new ArrayList<Double>();
    String similar = s.profiles().get(s.profiles().size() / 2).id();
    for (int i = 0; i < 80; i++) {
      long time = System.nanoTime();
      PaletteEngine.search(s, Filters.all(), null, similar, 100);
      times.add((System.nanoTime() - time) / 1e6);
    }
    Collections.sort(times);
    check(times.get(75) < 50, "similar matching p95 below 50ms (" + times.get(75) + ")");
  }

  @SubscribeEvent
  public static void tick(ClientTickEvent.Post event) {
    if (!Boolean.getBoolean("ebp.validation")
        || Boolean.getBoolean("ebp.validation.grid")
        || finished) return;
    try {
      var mc = Minecraft.getInstance();
      Files.createDirectories(output());
      if ((System.nanoTime() - start) / 1e9 > 600)
        throw new AssertionError("Validation timeout: " + service.status());
      if (service.status().state() == PaletteService.State.FAILED)
        throw new AssertionError(service.status());
      if (stage == 0) {
        if (service.snapshot() == null || mc.getOverlay() != null) return;
        Files.deleteIfExists(output().resolve("failure.txt"));
        catalog();
        mc.options.guiScale().set(2);
        GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1600, 1000);
        mc.resizeDisplay();
        service.setDraft(Draft.initial());
        mc.setScreen(new PaletteScreen());
        stage = Boolean.getBoolean("ebp.validation.corpus") ? 30 : 1;
        ticks = 0;
        return;
      }
      ticks++;
      if (ticks < 8) return;
      var screen = mc.screen instanceof PaletteScreen p ? p : null;
      switch (stage) {
        case 1 -> {
          capture("editor-empty");
          click(screen, button(screen.root(), "Generate", 0));
          stage = 2;
          ticks = 0;
        }
        case 2 -> {
          if (service.draft().slots().stream().anyMatch(s -> s.block() == null)) return;
          check(
              service.draft().slots().stream().map(Slot::block).distinct().count() == 5,
              "editor generates distinct blocks");
          capture("editor-generated");
          click(screen, button(screen.root(), "Edit color…", 0));
          stage = 3;
          ticks = 0;
        }
        case 3 -> {
          capture("editor-color-picker");
          var modal = screen.modal();
          var field =
              (TextField)
                  components(modal).stream()
                      .filter(c -> c instanceof TextField)
                      .findFirst()
                      .orElseThrow();
          field.setValue("#2573A4");
          click(screen, button(modal, "Apply", 0));
          check(
              service.draft().slots().getFirst().color() == 0x2573a4, "editor commits color lock");
          stage = 4;
          ticks = 0;
        }
        case 4 -> {
          capture("editor-color-lock");
          before = service.draft();
          click(screen, button(screen.root(), "Edit color…", 0));
          var modal = screen.modal();
          var field =
              (TextField)
                  components(modal).stream()
                      .filter(c -> c instanceof TextField)
                      .findFirst()
                      .orElseThrow();
          field.setValue("#FFFFFF");
          click(screen, button(modal, "Cancel", 0));
          check(before.equals(service.draft()), "editor color cancel preserves draft");
          stage = 5;
          ticks = 0;
        }
        case 5 -> {
          var second =
              components(screen.root()).stream()
                  .filter(c -> c instanceof SelectableCard)
                  .skip(1)
                  .findFirst()
                  .orElseThrow();
          click(screen, second);
          before = service.draft();
          click(screen, button(screen.root(), "Regenerate", 0));
          stage = 6;
          ticks = 0;
        }
        case 6 -> {
          for (int i = 0; i < 5; i++)
            if (i != 1)
              check(
                  before.slots().get(i).equals(service.draft().slots().get(i)),
                  "individual regeneration preserves slot " + i);
          // Each step rebuilds the screen, so look the stepper up again every time.
          for (int i = 0; i < 3; i++)
            components(screen.root()).stream()
                .filter(c -> c instanceof Stepper<?>)
                .map(c -> (Stepper<?>) c)
                .findFirst()
                .orElseThrow()
                .step(1);
          check(service.draft().slots().size() == 8, "editor grows to 8 slots");
          stage = 7;
          ticks = 0;
        }
        case 7 -> {
          capture("editor-eight-slots");
          mc.options.guiScale().set(3);
          mc.resizeDisplay();
          stage = 8;
          ticks = 0;
        }
        case 8 -> {
          click(screen, button(screen.root(), "Edit selected", 0));
          check(screen.modal() != null, "narrow screen opens search modal");
          stage = 81;
          ticks = 0;
        }
        case 81 -> {
          var outer =
              (ScrollView)
                  components(screen.modal()).stream()
                      .filter(c -> c instanceof ScrollView)
                      .findFirst()
                      .orElseThrow();
          outer.setScrollOffset(outer.maxScrollOffset());
          stage = 82;
          ticks = 0;
        }
        case 82 -> {
          capture("editor-narrow-search");
          var card =
              components(screen.modal()).stream()
                  .filter(c -> c instanceof ItemCard)
                  .findFirst()
                  .orElseThrow();
          click(screen, card);
          check(
              service.draft().slots().get(1).lock() == Lock.BLOCK, "search selection locks block");
          screen.closeModal();
          stage = 9;
          ticks = 0;
        }
        case 9 -> {
          before = service.draft();
          generation = service.status().generation();
          mc.reloadResourcePacks();
          stage = 10;
          ticks = 0;
        }
        case 10 -> {
          if (service.status().generation() <= generation) return;
          check(service.snapshot() == null, "resource reload invalidates current snapshot");
          stage = 11;
          ticks = 0;
        }
        case 11 -> {
          if (service.snapshot() == null) return;
          check(service.status().warm(), "unchanged resource reload uses warm cache");
          check(before.equals(service.draft()), "resource reload preserves draft");
          generation = service.status().generation();
          Files.writeString(
              mc.gameDirectory.toPath().resolve(PaletteService.DATA_DIRECTORY + "/index.json.gz"),
              "corrupt");
          mc.reloadResourcePacks();
          stage = 12;
          ticks = 0;
        }
        case 12 -> {
          if (!reloaded()) return;
          check(!service.status().warm(), "corrupt cache rebuilds");
          catalog();
          selectedPacks = new ArrayList<>(mc.getResourcePackRepository().getSelectedIds());
          oldFingerprint = service.snapshot().fingerprint();
          pack("ebp-validation-a", 0x00ff00);
          selectPacks("file/ebp-validation-a");
          stage = 13;
        }
        case 13 -> {
          if (!reloaded()) return;
          check(
              service.inspect(id("item_diff")).profile().dominant() == 0x00ff00,
              "resource pack changes effective item color");
          check(
              !oldFingerprint.equals(service.snapshot().fingerprint()),
              "resource content changes fingerprint");
          oldFingerprint = service.snapshot().fingerprint();
          pack("ebp-validation-a", 0xffff00);
          generation = service.status().generation();
          mc.reloadResourcePacks();
          stage = 14;
          ticks = 0;
        }
        case 14 -> {
          if (!reloaded()) return;
          check(
              service.inspect(id("item_diff")).profile().dominant() == 0xffff00,
              "same pack name with changed bytes rebuilds");
          check(
              !oldFingerprint.equals(service.snapshot().fingerprint()),
              "same-name edited pack changes fingerprint");
          pack("ebp-validation-b", 0x0000ff);
          selectPacks("file/ebp-validation-a", "file/ebp-validation-b");
          stage = 15;
        }
        case 15 -> {
          if (!reloaded()) return;
          check(
              service.inspect(id("item_diff")).profile().dominant() == 0x0000ff,
              "last resource pack takes precedence");
          oldFingerprint = service.snapshot().fingerprint();
          selectPacks("file/ebp-validation-b", "file/ebp-validation-a");
          stage = 16;
        }
        case 16 -> {
          if (!reloaded()) return;
          check(
              service.inspect(id("item_diff")).profile().dominant() == 0xffff00,
              "reordering packs changes effective color");
          check(
              !oldFingerprint.equals(service.snapshot().fingerprint()),
              "pack order changes fingerprint");
          staleQuery = service.generate(new Request(service.draft(), 3, -1));
          selectPacks();
          check(!service.current(generation), "old query generation becomes invalid");
          stage = 17;
        }
        case 17 -> {
          if (!reloaded()) return;
          service.rebuild();
          generation = service.status().generation();
          stage = 18;
          ticks = 0;
        }
        case 18 -> {
          if (service.status().state() != PaletteService.State.EXTRACTING) return;
          mc.reloadResourcePacks();
          stage = 19;
          ticks = 0;
        }
        case 19 -> {
          if (!reloaded()) return;
          check(
              service.snapshot().generation() > generation,
              "reload supersedes in-progress extraction");
          if (staleQuery.isDone() && !staleQuery.isCompletedExceptionally())
            check(
                !service.current(staleQuery.join().generation()),
                "completed old query cannot become current");
          mc.options.guiScale().set(2);
          mc.resizeDisplay();
          var settings =
              new net.minecraft.world.level.LevelSettings(
                  "EBP validation",
                  net.minecraft.world.level.GameType.CREATIVE,
                  false,
                  net.minecraft.world.Difficulty.PEACEFUL,
                  true,
                  new net.minecraft.world.level.GameRules(),
                  net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
          stage = 20;
          ticks = 0;
          mc.createWorldOpenFlows()
              .createFreshLevel(
                  "ebp-validation-" + System.currentTimeMillis(),
                  settings,
                  new net.minecraft.world.level.levelgen.WorldOptions(42, false, false),
                  access ->
                      access
                          .registryOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET)
                          .getHolderOrThrow(
                              net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT)
                          .value()
                          .createWorldDimensions(),
                  mc.screen);
        }
        case 20 -> {
          if (mc.player == null || mc.level == null || mc.screen != null) return;
          mc.player
              .getInventory()
              .setItem(
                  mc.player.getInventory().selected,
                  new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_LOG));
          mc.setScreen(new PaletteScreen());
          stage = 21;
          ticks = 0;
        }
        case 21 -> {
          click(screen, button(screen.root(), "Held", 0));
          check(
              service.draft().slots().getFirst().block().equals("minecraft:oak_log")
                  && service.draft().slots().getFirst().lock() == Lock.BLOCK,
              "held reference uses common eligibility and locks block");
          var heldBefore = service.draft();
          mc.player
              .getInventory()
              .setItem(
                  mc.player.getInventory().selected,
                  new net.minecraft.world.item.ItemStack(
                      net.minecraft.world.item.Items.OAK_STAIRS));
          click(screen, button(screen.root(), "Held", 0));
          check(service.draft().equals(heldBefore), "held stairs rejected by full-block filter");
          var pos = mc.player.blockPosition().below();
          mc.level.setBlock(
              pos, net.minecraft.world.level.block.Blocks.BRICKS.defaultBlockState(), 3);
          mc.hitResult =
              new net.minecraft.world.phys.BlockHitResult(
                  net.minecraft.world.phys.Vec3.atCenterOf(pos),
                  net.minecraft.core.Direction.UP,
                  pos,
                  false);
          click(screen, button(screen.root(), "Looked at", 0));
          check(
              service.draft().slots().getFirst().block().equals("minecraft:bricks"),
              "targeted reference uses common eligibility");
          var targetBefore = service.draft();
          mc.level.setBlock(
              pos, net.minecraft.world.level.block.Blocks.OAK_STAIRS.defaultBlockState(), 3);
          click(screen, button(screen.root(), "Looked at", 0));
          check(
              service.draft().equals(targetBefore),
              "targeted stairs rejected by full-block filter");
          click(screen, button(screen.root(), "Take all", 0));
          check(hotbarMatches(mc.player.getInventory()), "Creative take-all fills the hotbar");
          stage = 22;
          ticks = 0;
        }
        case 22 -> {
          check(
              hotbarMatches(
                  mc.getSingleplayerServer()
                      .getPlayerList()
                      .getPlayer(mc.player.getUUID())
                      .getInventory()),
              "take-all reaches the server inventory");
          capture("editor-in-world");
          mc.setScreen(
              new net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen(
                  mc.player,
                  mc.player.connection.enabledFeatures(),
                  mc.options.operatorItemsTab().get()));
          stage = 23;
          ticks = 0;
        }
        case 23 -> {
          capture("creative-inventory-reference");
          check(
              mc.screen
                  instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen,
              "real Creative inventory renders alongside default-item profiles");
          finish();
        }
        case 30 -> {
          var root = new AbsoluteLayout();
          int x = 12;
          for (String namespace :
              Boolean.getBoolean("ebp.validation.small")
                  ? List.of("minecraft", "rechiseled")
                  : List.of("minecraft", "create", "chipped", "rechiseled")) {
            var profiles =
                service.snapshot().profiles().stream()
                    .filter(p -> p.id().startsWith(namespace + ":"))
                    .limit(3)
                    .toList();
            check(!profiles.isEmpty(), "conventional profiles from " + namespace);
            var column = new Column(6);
            column.add(new Label(net.minecraft.network.chat.Component.literal(namespace)));
            for (var profile : profiles) {
              var stack =
                  new net.minecraft.world.item.ItemStack(
                      BuiltInRegistries.BLOCK.get(
                          net.minecraft.resources.ResourceLocation.parse(profile.id())));
              column.add(new ItemPreview(stack, 64));
              column.add(
                  new Label(
                      net.minecraft.network.chat.Component.literal(profile.id().split(":")[1])));
              var swatches = column.add(new Row(2));
              for (var swatch : profile.colors())
                swatches.add(new ColorSwatch(swatch.rgb(), false, () -> {}));
            }
            root.addAt(new Panel(column), new Bounds(x, 10, 185, 470));
            x += 195;
          }
          mc.setScreen(
              new UiScreen(
                  net.minecraft.network.chat.Component.literal("Corpus appearance comparison"),
                  root));
          stage = 31;
          ticks = 0;
        }
        case 31 -> {
          capture("corpus-item-profile-comparison");
          finish();
        }
      }
    } catch (Throwable error) {
      finished = true;
      try {
        Files.writeString(
            output().resolve("failure.txt"),
            error.toString() + "\n" + Arrays.toString(error.getStackTrace()));
      } catch (Exception ignored) {
      }
      throw new IllegalStateException("EBP runtime validation failed", error);
    }
  }
}

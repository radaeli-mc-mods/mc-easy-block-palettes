package com.radaeli.easyblockpalettes.client;

import com.radaeli.easyblockpalettes.domain.Palette.*;
import com.radaeli.ruilib.ui.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Product composition only; all reusable rendering, input, picker and scrolling live in R-UI Lib.
 */
public final class PaletteScreen extends UiScreen {
  private final AbsoluteLayout canvas;
  private final PaletteService service = PaletteService.INSTANCE;
  private Draft draft;
  private int selected;
  private String query = "";
  private Component message = tr("message.start");
  private Modal editorModal;
  private boolean alternatives, busy;
  private long requestSerial, seenGeneration = -1;
  private long searchSerial;
  private PaletteService.State seenState;
  private ScrollView results;
  private Button statusLine;
  private ScrollView cards;
  private boolean editing;
  private boolean refreshAfterModal;
  // Colors the last generations aimed at, per slot; cleared whenever the draft is edited.
  private List<Integer> targets = List.of();

  public PaletteScreen() {
    this(new AbsoluteLayout());
  }

  private PaletteScreen(AbsoluteLayout root) {
    super(Component.literal("Easy Block Palettes"), root, localTheme());
    canvas = root;
    draft = service.draft();
  }

  private static UiTheme localTheme() {
    var t = UiTheme.DARK.tokens();
    return new UiTheme(
        UiTheme.DARK.palette(),
        new UiTokens(
            Insets.all(6),
            Insets.all(4),
            4,
            6,
            10,
            Insets.symmetric(6, 4),
            40,
            20,
            t.typography(),
            new UiRadii(0, 0, 0, 0),
            t.motion()));
  }

  private static Component text(String value) {
    return Component.literal(value);
  }

  private static Component tr(String key, Object... args) {
    return Component.translatable("easy_block_palettes." + key, args);
  }

  private static String hex(int rgb) {
    return String.format("%06X", rgb);
  }

  private Button button(Component title, Runnable action) {
    return new Button(title, action);
  }

  @Override
  protected void init() {
    super.init();
    rebuild();
  }

  @Override
  public boolean isPauseScreen() {
    return false;
  }

  private void place(UiComponent component, int x, int y, int w, int h) {
    canvas.addAt(component, new Bounds(x, y, Math.max(0, w), Math.max(0, h)));
  }

  private void clear(UiContainer container) {
    for (var child : List.copyOf(container.children())) container.remove(child);
  }

  private void rebuild() {
    if (font == null) return;
    UiComponent previousFocus = focusedComponent();
    int scroll = cards == null ? 0 : cards.scrollOffset();
    searchSerial++;
    results = null;
    clear(canvas);
    int available = width - 16;
    boolean wide = width >= 720;
    if (wide && modal() != null && modal() == editorModal) closeModal();
    int side = wide ? 280 : 0, main = available - (wide ? side + 8 : 0);
    place(new Label(tr("screen.heading")), 8, 8, available, 14);
    Row actions = new Row(4);
    actions.add(button(tr("action.generate"), () -> generate(-1, false)));
    var random = actions.add(button(tr("action.random"), () -> generate(-1, true)));
    random.tooltip(tr("action.random.tooltip"));
    actions.add(button(tr("action.edit_selected"), this::showSearch));
    actions.add(button(tr("action.filters"), this::filters));
    if (creative()) {
      var take = actions.add(button(tr("action.take_all"), this::takeAll));
      take.setEnabled(draft.slots().stream().anyMatch(s -> !stack(s.block()).isEmpty()));
      take.tooltip(tr("action.take_all.tooltip"), tr("action.take_all.tooltip_order"));
    }
    var toolbar = new HorizontalScrollView(0);
    actions.setPreferredSize(null, 24);
    toolbar.add(actions);
    place(toolbar, 8, 26, available, 34);
    Row options = new Row(4);
    options.add(
        new Select<>(
            Arrays.stream(Harmony.values())
                .map(h -> new Select.Option<>(h, tr(key("harmony", h))))
                .toList(),
            draft.harmony(),
            h -> {
              draft = draft.withHarmony(h);
              save();
            }));
    options.add(
        new Select<>(
            Arrays.stream(Variation.values())
                .map(v -> new Select.Option<>(v, tr(key("variation", v))))
                .toList(),
            draft.variation(),
            v -> {
              draft = draft.withVariation(v);
              save();
            }));
    options.add(
        new Select<>(
            Arrays.stream(Priority.values())
                .map(p -> new Select.Option<>(p, tr(key("priority", p))))
                .toList(),
            draft.priority(),
            p -> {
              draft = draft.withPriority(p);
              save();
            }));
    options.add(button(text("−"), () -> resize(draft.slots().size() - 1)));
    options.add(new Label(tr("options.slot_count", draft.slots().size())));
    options.add(button(text("+"), () -> resize(draft.slots().size() + 1)));
    var optionBar = new HorizontalScrollView(0);
    options.setPreferredSize(null, 24);
    optionBar.add(options);
    place(optionBar, 8, 62, main, 28);
    int maximum = draft.slots().size() == 5 || draft.slots().size() == 6 ? 3 : 4;
    int count =
        Math.max(1, Math.min(Math.min(maximum, draft.slots().size()), (main - 16 + 8) / 152));
    Grid grid = new Grid(count, 8);
    int cellWidth = Math.max(1, (main - 16 - 8 * (count - 1)) / count);
    for (int i = 0; i < draft.slots().size(); i++) grid.add(card(i, cellWidth));
    cards = new ScrollView(0);
    cards.add(new Panel(grid, Insets.symmetric(8, 4)));
    place(cards, 8, 92, main, Math.max(40, height - 151));
    if (wide) {
      editing = false;
      place(editorPanel(), width - 8 - side, 62, side, Math.max(40, height - 121));
    }
    statusLine =
        button(
            text(""),
            () -> {
              service.rebuild();
              message = tr("message.rebuilding");
            });
    place(statusLine, 8, height - 51, available, 20);
    var notice = new Label(text(fit(message.getString(), available)));
    notice.tooltip(message);
    place(notice, 8, height - 25, available, 14);
    layoutRoot(theme());
    cards.setScrollOffset(scroll);
    updateStatus();
    if (wide) refreshResults();
    else if (editing) openEditorModal();
    restoreFocus(previousFocus);
  }

  private void restoreFocus(UiComponent previous) {
    if (previous == null) return;
    UiComponent active = modal() == null ? canvas : modal();
    var components = new ArrayList<UiComponent>();
    active.visitComponents(components::add);
    if (previous instanceof SelectableCard && modal() == null) {
      components.stream()
          .filter(c -> c instanceof SelectableCard card && card.isSelected())
          .findFirst()
          .ifPresent(this::focusComponent);
    } else if (previous instanceof SegmentedControl) {
      components.stream()
          .filter(c -> c instanceof SegmentedControl)
          .findFirst()
          .ifPresent(this::focusComponent);
    } else if (previous instanceof IconButton && modal() == null) {
      for (var c : components)
        if (c instanceof SelectableCard card && card.isSelected())
          card.visitComponents(
              child -> {
                if (child instanceof IconButton) focusComponent(child);
              });
    } else if (previous instanceof ColorSwatch swatch && modal() == null) {
      for (var c : components)
        if (c instanceof SelectableCard card && card.isSelected()) {
          var children = new ArrayList<UiComponent>();
          card.visitComponents(children::add);
          children.stream()
              .filter(child -> child instanceof ColorSwatch chip && chip.rgb() == swatch.rgb())
              .findFirst()
              .ifPresent(this::focusComponent);
        }
    } else if (previous instanceof Button button) {
      components.stream()
          .filter(c -> c instanceof Button b && b.label().equals(button.label()) && b.isEnabled())
          .findFirst()
          .ifPresent(this::focusComponent);
    }
  }

  private String fit(String value, int pixels) {
    if (font.width(value) <= pixels) return value;
    return font.plainSubstrByWidth(value, Math.max(0, pixels - 8)) + "…";
  }

  private String slotName(Slot slot) {
    if (slot.block() == null) return tr("slot.empty_name").getString();
    var item = stack(slot.block());
    return item.isEmpty() ? slot.block() : item.getHoverName().getString();
  }

  private Profile profile(Slot slot) {
    var entry = slot.block() == null ? null : service.inspect(slot.block());
    return entry == null ? null : entry.profile();
  }

  private Component lockLabel(Slot slot) {
    return tr(
        switch (slot.lock()) {
          case NONE -> "lock.free";
          case BLOCK -> "lock.keep_block";
          case COLOR -> "lock.keep_color";
        });
  }

  private void select(int index, boolean open) {
    selected = index;
    searchSerial++;
    query = "";
    alternatives = false;
    requestSerial++;
    busy = false;
    editing = open && width < 720;
    rebuild();
  }

  private void toggleBlock(int index) {
    selected = index;
    var slot = draft.slots().get(index);
    if (slot.block() == null) return;
    setSlot(
        index, new Slot(slot.block(), slot.lock() == Lock.BLOCK ? Lock.NONE : Lock.BLOCK, null));
  }

  private UiComponent card(int index, int cellWidth) {
    var slot = draft.slots().get(index);
    var profile = profile(slot);
    Column content = new Column(4);
    Row heading = content.add(new Row(4));
    heading.add(new Label(tr("slot.title", index + 1)));
    heading.add(Spacer.flex());
    var lock =
        heading.add(
            new IconButton(
                tr(slot.lock() == Lock.BLOCK ? "lock.release" : "lock.keep"),
                slot.lock() == Lock.BLOCK
                    ? IconButton.Symbol.LOCK_CLOSED
                    : IconButton.Symbol.LOCK_OPEN,
                () -> toggleBlock(index)));
    lock.setEnabled(slot.block() != null);
    lock.setPreferredSize(24, 22);
    lock.tooltip(
        tr(
            slot.lock() == Lock.BLOCK
                ? "lock.release.tooltip"
                : slot.lock() == Lock.COLOR ? "lock.replace_color.tooltip" : "lock.keep.tooltip"));
    Row preview = content.add(new Row(0));
    preview.add(Spacer.flex());
    preview.add(new ItemPreview(stack(slot.block()), 48));
    preview.add(Spacer.flex());
    var name = content.add(new Label(text(fit(slotName(slot), cellWidth - 16))));
    name.tooltip(
        text(slotName(slot)), slot.block() == null ? tr("slot.choose") : text(slot.block()));
    Row swatches = content.add(new Row(3));
    swatches.setPreferredSize(null, 20);
    if (profile != null)
      for (var swatch : profile.colors()) {
        var chip =
            swatches.add(
                new ColorSwatch(
                    swatch.rgb(),
                    slot.lock() == Lock.COLOR && Objects.equals(slot.color(), swatch.rgb()),
                    () -> {
                      selected = index;
                      message = tr("message.color_locked");
                      setSlot(index, new Slot(slot.block(), Lock.COLOR, swatch.rgb()));
                      if (width < 720) {
                        editing = true;
                        openEditorModal();
                      }
                    }));
        chip.setPreferredSize(20, 20);
        chip.tooltip(
            text(String.format("#%06X · %.1f%%", swatch.rgb(), 100 * swatch.weight())),
            tr("swatch.tooltip"));
      }
    Row state = content.add(new Row(4));
    if (slot.lock() == Lock.COLOR) {
      var chip = state.add(new ColorSwatch(slot.color(), true, () -> select(index, true)));
      chip.setPreferredSize(14, 14);
    }
    Integer aimed = index < targets.size() ? targets.get(index) : null;
    if (slot.lock() == Lock.NONE && aimed != null) {
      var chip =
          state.add(
              new ColorSwatch(
                  aimed,
                  false,
                  () -> {
                    selected = index;
                    message = tr("message.target_locked");
                    setSlot(index, new Slot(slot.block(), Lock.COLOR, aimed));
                  }));
      chip.setPreferredSize(14, 14);
      chip.tooltip(tr("target.tooltip", hex(aimed)), tr("target.tooltip_hint"));
    }
    state.add(new Label(lockLabel(slot)));
    var entry = slot.block() == null ? null : service.inspect(slot.block());
    Component warning =
        entry == null && slot.block() != null || entry != null && !entry.eligible()
            ? tr("slot.unavailable")
            : entry != null && !draft.filters().accepts(entry)
                ? tr("slot.outside_filters")
                : text("");
    var note = content.add(new Label(text(fit(warning.getString(), cellWidth - 16)), 0xffffbd70));
    note.setPreferredSize(null, 12);
    note.tooltip(warning);
    var card = new SelectableCard(content, selected == index, () -> select(index, true));
    card.tooltip(
        text(slotName(slot)),
        slot.block() == null ? tr("slot.empty") : text(slot.block()),
        tr("slot.edit_hint", lockLabel(slot)));
    card.setPreferredSize(null, 164);
    return card;
  }

  private UiComponent editorPanel() {
    var slot = draft.slots().get(selected);
    var profile = profile(slot);
    Column content = new Column(5);
    content.add(new Label(tr("slot.title_named", selected + 1, fit(slotName(slot), 180))));
    if (slot.block() != null) {
      var id = content.add(new Label(text(fit(slot.block(), 245))));
      id.tooltip(text(slot.block()));
    }
    var modes =
        content.add(
            new SegmentedControl<>(
                List.of(
                    new SegmentedControl.Option<>(Lock.NONE, tr("editor.mode.free")),
                    new SegmentedControl.Option<>(
                        Lock.BLOCK, tr("editor.mode.block"), slot.block() != null),
                    new SegmentedControl.Option<>(Lock.COLOR, tr("editor.mode.color"))),
                slot.lock(),
                this::setLock));
    modes.tooltip(
        tr("editor.mode.free.tooltip"),
        tr("editor.mode.block.tooltip"),
        tr("editor.mode.color.tooltip"));
    content.add(
        new Label(
            tr(
                switch (slot.lock()) {
                  case NONE -> "editor.state.free";
                  case BLOCK -> "editor.state.block";
                  case COLOR -> "editor.state.color";
                })));
    if (slot.lock() == Lock.COLOR) {
      Row target = content.add(new Row(4));
      var chip =
          target.add(new ColorSwatch(slot.color(), true, () -> pickColor(selected, slot.color())));
      chip.setPreferredSize(18, 18);
      target.add(new Label(tr("editor.target", hex(slot.color()))));
    }
    var entry = slot.block() == null ? null : service.inspect(slot.block());
    if (entry != null && !draft.filters().accepts(entry))
      content.add(new Label(tr("editor.outside_filters"), 0xffffbd70));
    Row refs = content.add(new Row(4));
    refs.add(button(tr("editor.held"), this::fromHand));
    refs.add(button(tr("editor.looked_at"), this::fromTarget));
    content.add(
        button(
            tr("editor.edit_color"),
            () ->
                pickColor(
                    selected,
                    slot.color() != null
                        ? slot.color()
                        : profile == null ? 0x808080 : profile.dominant())));
    Row actions = content.add(new Row(4));
    var regenerate = actions.add(button(tr("editor.regenerate"), () -> generate(selected, false)));
    regenerate.setEnabled(slot.lock() != Lock.BLOCK);
    regenerate.tooltip(
        tr(slot.lock() == Lock.BLOCK ? "editor.regenerate.locked" : "editor.regenerate.tooltip"));
    actions.add(button(tr("editor.clear"), () -> setSlot(selected, Slot.empty())));
    if (slot.lock() == Lock.BLOCK) content.add(new Label(tr("editor.release_hint")));
    content.add(searchPanel());
    var scroll = new ScrollView(0);
    scroll.add(content);
    return new Panel(scroll, Insets.all(6));
  }

  private void setLock(Lock lock) {
    var slot = draft.slots().get(selected);
    if (lock == Lock.BLOCK && slot.block() == null) return;
    if (lock == Lock.COLOR) {
      var profile = profile(slot);
      Integer color =
          slot.color() != null ? slot.color() : profile == null ? null : profile.dominant();
      if (color == null) {
        pickColor(selected, 0x808080);
        return;
      }
      setSlot(selected, new Slot(slot.block(), lock, color));
    } else setSlot(selected, new Slot(slot.block(), lock, null));
  }

  private void openEditorModal() {
    closeModal();
    editing = true;
    results = null;
    editorModal =
        new Modal(tr("editor.title", selected + 1), editorPanel(), 320, Math.max(180, height - 24))
            .setHeaderAction(
                button(
                    tr("common.close"),
                    () -> {
                      editing = false;
                      closeModal();
                    }))
            .setOnClose(
                () -> {
                  editing = false;
                  searchSerial++;
                  results = null;
                });
    showModal(editorModal);
    refreshResults();
  }

  private String shorten(String value, int length) {
    return value.length() <= length ? value : value.substring(0, length - 1) + "…";
  }

  private UiComponent searchPanel() {
    Column panel = new Column(4);
    var search = panel.add(new SearchField(tr("search.hint")));
    search.setValue(query);
    search.setResponder(
        value -> {
          query = value;
          alternatives = false;
          refreshResults();
        });
    panel.add(
        button(
            tr(alternatives ? "search.showing_alternatives" : "search.show_alternatives"),
            () -> {
              alternatives = !alternatives;
              refreshResults();
            }));
    results = panel.add(new ScrollView(3));
    results.setPreferredSize(null, 160);
    return new Panel(panel);
  }

  private void showSearch() {
    if (width >= 720) {
      refreshResults();
      return;
    }
    editing = true;
    openEditorModal();
  }

  private void refreshResults() {
    if (results == null) return;
    var target = results;
    clear(target);
    var snapshot = service.snapshot();
    if (snapshot == null) {
      target.add(new Label(tr("search.not_ready")));
      relayoutResults();
      return;
    }
    long serial = ++searchSerial;
    int targetSlot = selected;
    Filters activeFilters = draft.filters();
    if (alternatives) {
      var slot = draft.slots().get(selected);
      target.add(new Label(tr("search.finding")));
      relayoutResults();
      service
          .search(
              draft.filters(),
              slot.lock() == Lock.COLOR ? slot.color() : null,
              slot.block(),
              100,
              draft.priority())
          .whenComplete(
              (matches, error) ->
                  Minecraft.getInstance()
                      .execute(
                          () -> {
                            if (serial != searchSerial
                                || selected != targetSlot
                                || !draft.filters().equals(activeFilters)
                                || results != target
                                || !service.current(snapshot.generation())) return;
                            clear(target);
                            if (error == null)
                              populateResults(
                                  target, matches.matches().stream().map(Match::id).toList());
                            else {
                              target.add(new Label(tr("search.cancelled")));
                              relayoutResults();
                            }
                          }));
      return;
    }
    populateResults(
        target,
        snapshot.catalog().values().stream()
            .filter(Entry::eligible)
            .filter(draft.filters()::accepts)
            .map(Entry::id)
            .toList());
  }

  private void populateResults(ScrollView target, List<String> ids) {
    String lower = query.toLowerCase(Locale.ROOT);
    int count = 0;
    for (String id : ids) {
      var item = stack(id);
      String name = item.getHoverName().getString();
      if (!id.toLowerCase(Locale.ROOT).contains(lower)
          && !name.toLowerCase(Locale.ROOT).contains(lower)) continue;
      var card = target.add(new ItemCard(item, text(shorten(name, 23)), () -> choose(id)));
      card.tooltip(text(name), text(id));
      if (++count >= 100) break;
    }
    if (count == 0) target.add(new Label(tr("search.empty")));
    relayoutResults();
  }

  private void relayoutResults() {
    layoutRoot(theme());
    if (modal() != null) modal().layoutInScreen(font, theme(), width, height);
  }

  private ItemStack stack(String id) {
    if (id == null) return ItemStack.EMPTY;
    var key = ResourceLocation.tryParse(id);
    return key == null || !BuiltInRegistries.BLOCK.containsKey(key)
        ? ItemStack.EMPTY
        : new ItemStack(BuiltInRegistries.BLOCK.get(key));
  }

  private void choose(String id) {
    var entry = service.inspect(id);
    if (entry == null || !entry.eligible()) {
      notice(tr("message.no_profile"));
      return;
    }
    if (!draft.filters().accepts(entry)) {
      notice(tr("message.filtered"));
      return;
    }
    setSlot(selected, new Slot(id, Lock.BLOCK, null));
  }

  private void fromHand() {
    var player = Minecraft.getInstance().player;
    if (player == null) return;
    if (player.getMainHandItem().getItem() instanceof BlockItem item)
      choose(BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString());
    else notice(tr("message.hold_block"));
  }

  private void fromTarget() {
    var mc = Minecraft.getInstance();
    if (mc.level != null && mc.hitResult instanceof BlockHitResult hit)
      choose(
          BuiltInRegistries.BLOCK
              .getKey(mc.level.getBlockState(hit.getBlockPos()).getBlock())
              .toString());
    else notice(tr("message.look_at_block"));
  }

  private static boolean creative() {
    var mode = Minecraft.getInstance().gameMode;
    return Minecraft.getInstance().player != null
        && mode != null
        && mode.getPlayerMode().isCreative();
  }

  /** Palette slot i goes to hotbar slot i, the same way Creative pick-block fills the hand. */
  private void takeAll() {
    var mc = Minecraft.getInstance();
    if (!creative()) {
      notice(tr("message.creative_only"));
      return;
    }
    var inventory = mc.player.getInventory();
    int taken = 0;
    for (int i = 0; i < draft.slots().size(); i++) {
      var item = stack(draft.slots().get(i).block());
      if (item.isEmpty()) continue;
      item.setCount(item.getMaxStackSize());
      inventory.setItem(i, item);
      mc.gameMode.handleCreativeModeItemAdd(item, 36 + i);
      taken++;
    }
    notice(
        taken == 0
            ? tr("message.nothing_taken")
            : tr(taken == 1 ? "message.taken_one" : "message.taken_many", taken));
  }

  private void setSlot(int index, Slot slot) {
    draft = draft.withSlot(index, slot);
    save();
    rebuild();
  }

  private void save() {
    targets = List.of();
    requestSerial++;
    busy = false;
    searchSerial++;
    service.setDraft(draft);
  }

  private void notice(Component value) {
    message = value;
    rebuild();
  }

  private void resize(int count) {
    if (count < 2 || count > 8) return;
    try {
      draft = draft.resize(count);
      selected = Math.min(selected, count - 1);
      save();
      rebuild();
    } catch (IllegalArgumentException e) {
      notice(tr("message.unlock_trailing"));
    }
  }

  private void pickColor(int index, int initial) {
    boolean returnToEditor = editing;
    editing = false;
    var scroll = new ScrollView(0);
    Runnable back = this::closeModal;
    scroll.add(
        new ColorPicker(
            initial,
            color -> {
              var old = draft.slots().get(index);
              closeModal();
              setSlot(index, new Slot(old.block(), Lock.COLOR, color));
            },
            back));
    showModal(
        new Modal(tr("color.title", index + 1), scroll, 270, 270)
            .setOnClose(
                () -> {
                  editing = returnToEditor;
                  refreshAfterModal = true;
                }));
  }

  private void filters() {
    editing = false;
    Column content = new Column(3);
    var selectedTypes = EnumSet.noneOf(BlockType.class);
    selectedTypes.addAll(draft.filters().allowedTypes());
    content.add(new Label(tr("filters.namespaces")));
    var namespaces = content.add(new TextField());
    namespaces.setValue(String.join(",", new TreeSet<>(draft.filters().namespaces())));
    content.add(new Label(tr("filters.ignored")));
    var ignored = content.add(new TextField());
    ignored.setMaxLength(16000);
    ignored.setValue(String.join(",", new TreeSet<>(draft.filters().ignored())));
    var totals = content.add(new Label(text("")));
    Map<BlockType, Toggle> toggles = new EnumMap<>(BlockType.class);
    Map<BlockType, Label> counts = new EnumMap<>(BlockType.class);
    Runnable update =
        () -> {
          var base =
              new Filters(
                  csv(namespaces.value()), csv(ignored.value()), EnumSet.allOf(BlockType.class));
          var snapshot = service.snapshot();
          long total = 0;
          for (var type : BlockType.values()) {
            long n =
                snapshot == null
                    ? 0
                    : snapshot.catalog().values().stream()
                        .filter(Entry::eligible)
                        .filter(base::accepts)
                        .filter(e -> e.type() == type)
                        .count();
            if (selectedTypes.contains(type)) total += n;
            var label = counts.get(type);
            if (label != null) label.setText(tr("filters.eligible", n));
          }
          totals.setText(
              tr(selectedTypes.isEmpty() ? "filters.total_no_types" : "filters.total", total));
        };
    Row presets = content.add(new Row(4));
    java.util.function.Consumer<Set<BlockType>> replace =
        types -> {
          selectedTypes.clear();
          selectedTypes.addAll(types);
          toggles.forEach((type, toggle) -> toggle.setSelected(selectedTypes.contains(type)));
          update.run();
        };
    presets.add(button(tr("filters.all"), () -> replace.accept(EnumSet.allOf(BlockType.class))));
    presets.add(button(tr("filters.none"), () -> replace.accept(Set.of())));
    presets.add(
        button(tr("filters.full_only"), () -> replace.accept(Set.of(BlockType.FULL_BLOCK))));
    Row groups = content.add(new Row(4));
    java.util.function.Consumer<Set<BlockType>> add =
        types -> {
          selectedTypes.addAll(types);
          toggles.forEach((type, toggle) -> toggle.setSelected(selectedTypes.contains(type)));
          update.run();
        };
    groups.add(
        button(
            tr("filters.slabs_stairs"),
            () -> add.accept(Set.of(BlockType.SLAB, BlockType.STAIRS))));
    groups.add(
        button(
            tr("filters.fences_walls"),
            () -> add.accept(Set.of(BlockType.FENCE, BlockType.FENCE_GATE, BlockType.WALL))));
    for (var type : BlockType.values()) {
      Row row = content.add(new Row(8));
      var toggle =
          row.add(
              new Toggle(
                  tr(key("type", type)),
                  selectedTypes.contains(type),
                  value -> {
                    if (value) selectedTypes.add(type);
                    else selectedTypes.remove(type);
                    update.run();
                  }));
      toggle.setPreferredSize(180, 22);
      toggles.put(type, toggle);
      counts.put(type, row.add(new Label(text(""))));
    }
    var feedback = content.add(new Label(text(""), 0xffffbd70));
    Row actions = content.add(new Row(4));
    actions.add(
        button(
            tr("common.apply"),
            () -> {
              var ns = csv(namespaces.value());
              var skip = csv(ignored.value());
              if (ns.stream().anyMatch(n -> !n.matches("[a-z0-9_.-]+"))
                  || skip.stream()
                      .anyMatch(id -> ResourceLocation.tryParse(id) == null || !id.contains(":"))) {
                var invalid = tr("filters.invalid");
                feedback.setText(text(shorten(invalid.getString(), 45)));
                feedback.tooltip(invalid);
                return;
              }
              draft = draft.withFilters(new Filters(ns, skip, selectedTypes));
              save();
              closeModal();
              rebuild();
            }));
    actions.add(button(tr("common.cancel"), this::closeModal));
    namespaces.setResponder(value -> update.run());
    ignored.setResponder(value -> update.run());
    update.run();
    var scroll = new ScrollView(0);
    scroll.add(content);
    showModal(
        new Modal(tr("filters.title"), scroll, 370, Math.max(180, Math.min(490, height - 24)))
            .setHeaderAction(button(tr("common.close"), this::closeModal)));
  }

  /** Translation key suffix of an enum constant, such as harmony.split_complementary. */
  private static String key(String prefix, Enum<?> value) {
    return prefix + "." + value.name().toLowerCase(Locale.ROOT);
  }

  private static Component describe(List<Issue> issues) {
    var line = Component.empty();
    for (var issue : issues) {
      if (!line.getSiblings().isEmpty()) line.append("; ");
      line.append(
          switch (issue.code()) {
            case UNAVAILABLE_REFERENCE ->
                tr("issue.unavailable_reference", issue.slot(), issue.block());
            case DUPLICATE_BLOCK -> tr("issue.duplicate_block", issue.block());
            case NO_CANDIDATES -> tr("issue.no_candidates");
            case INSUFFICIENT_CANDIDATES -> tr("issue.insufficient_candidates", issue.slot());
          });
    }
    return line;
  }

  private Set<String> csv(String value) {
    var result = new TreeSet<String>();
    for (String part : value.split(",")) if (!part.isBlank()) result.add(part.trim());
    return result;
  }

  private void generate(int slot, boolean random) {
    if (busy) return;
    var snapshot = service.snapshot();
    if (snapshot == null) {
      notice(tr("message.wait_index"));
      return;
    }
    Draft input =
        random ? draft.withSlots(Collections.nCopies(draft.slots().size(), Slot.empty())) : draft;
    long serial = ++requestSerial;
    busy = true;
    message = tr("message.generating");
    service
        .generate(new Request(input, new Random().nextLong(), slot))
        .whenComplete(
            (result, error) ->
                Minecraft.getInstance()
                    .execute(
                        () -> {
                          if (serial != requestSerial || Minecraft.getInstance().screen != this)
                            return;
                          busy = false;
                          if (error != null) {
                            notice(tr("message.cancelled"));
                            return;
                          }
                          if (!service.current(result.generation())) return;
                          draft = result.draft();
                          service.setDraft(draft);
                          // An individual regeneration keeps the other slots' earlier targets.
                          var aimed =
                              new ArrayList<Integer>(
                                  targets.size() == result.targets().size()
                                      ? targets
                                      : Collections.nCopies(result.targets().size(), null));
                          for (int i = 0; i < aimed.size(); i++)
                            if (result.targets().get(i) != null)
                              aimed.set(i, result.targets().get(i));
                          targets = aimed;
                          message =
                              result.issues().isEmpty()
                                  ? tr("message.generated")
                                  : describe(result.issues());
                          rebuild();
                        }));
  }

  @Override
  public void tick() {
    super.tick();
    if (refreshAfterModal) {
      refreshAfterModal = false;
      rebuild();
    }
    var status = service.status();
    if (status.generation() != seenGeneration || status.state() != seenState) {
      seenGeneration = status.generation();
      seenState = status.state();
      requestSerial++;
      busy = false;
      rebuild();
    }
    if (editing && modal() == null && width < 720) openEditorModal();
    updateStatus();
  }

  private void updateStatus() {
    if (statusLine == null) return;
    var status = service.status();
    statusLine.setLabel(
        tr(
            status.warm() ? "status.line_cached" : "status.line",
            tr(key("state", status.state())),
            status.complete(),
            status.total(),
            status.detail()));
  }

  @Override
  public void removed() {
    requestSerial++;
    service.setDraft(draft);
    super.removed();
  }
}

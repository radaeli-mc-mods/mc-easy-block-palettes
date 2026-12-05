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
 *
 * <p>The screen is split into fixed regions (title, actions, options, body, status bar) whose
 * heights are measured from their content; everything inside a region is laid out by rows and
 * columns with the theme's spacing tokens.
 */
public final class PaletteScreen extends UiScreen {
  /** Below this GUI width the side editor becomes a modal. */
  private static final int WIDE = 720;

  private static final int SIDE = 280;
  private static final int CARD_MIN_WIDTH = 144;
  private static final int PROGRESS_WIDTH = 96;

  private final AbsoluteLayout canvas;
  private final PaletteService service = PaletteService.INSTANCE;
  private Draft draft;
  private int selected;
  private String query = "";
  private Modal editorModal;
  private boolean alternatives, busy;
  private long requestSerial, seenGeneration = -1;
  private long searchSerial;
  private PaletteService.State seenState;
  private ScrollView results;
  private Label statusLabel;
  private ProgressBar progress;
  private Button generateButton, randomButton;
  private ScrollView cards;
  private boolean editing;
  private boolean refreshAfterModal;
  // Colors the last generations aimed at, per slot; cleared whenever the draft is edited.
  private List<Integer> targets = List.of();

  public PaletteScreen() {
    this(new AbsoluteLayout());
  }

  private PaletteScreen(AbsoluteLayout root) {
    super(Component.literal("Easy Block Palettes"), root, UiTheme.WORKSHOP);
    canvas = root;
    draft = service.draft();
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

  private IconButton closeButton(Runnable action) {
    var close = new IconButton(tr("common.close"), UiIcons.CLOSE, action);
    close.tooltip(tr("common.close"));
    return close;
  }

  private int gap() {
    return theme().tokens().mediumGap();
  }

  private int margin() {
    return theme().tokens().panelPadding().left();
  }

  private Label muted(Component value) {
    return new Label(value, theme().palette().mutedText());
  }

  private Label warning(Component value) {
    return new Label(value, theme().palette().warning());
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

  private int measuredHeight(UiComponent component, int width) {
    return component.measureNatural(font, theme(), width, height).height();
  }

  /** A row that scrolls sideways only when it does not fit, so it reserves no scrollbar space. */
  private UiComponent fitOrScroll(Row row, int width) {
    if (row.measureNatural(font, theme(), 8192, height).width() <= width) return row;
    var scroll = new HorizontalScrollView(0);
    scroll.add(row);
    return scroll;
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
    int m = margin(), gap = gap();
    int available = width - 2 * m;
    boolean wide = width >= WIDE;
    if (wide && modal() != null && modal() == editorModal) closeModal();
    int y = m;
    // The Workshop theme draws dark text meant for its warm-gray surfaces, so every region sits
    // on one window-sized panel instead of directly over the world.
    place(new Panel(Spacer.fixed(0)), 0, 0, width, height);

    var header = header();
    int headerHeight = measuredHeight(header, available);
    place(header, m, y, available, headerHeight);
    y += headerHeight + gap;

    var actions = fitOrScroll(actions(wide), available);
    int actionsHeight = measuredHeight(actions, available);
    place(actions, m, y, available, actionsHeight);
    y += actionsHeight + gap;

    var options = fitOrScroll(options(), available);
    int optionsHeight = measuredHeight(options, available);
    place(options, m, y, available, optionsHeight);
    y += optionsHeight + gap;

    var footer = footer(available);
    int footerHeight = measuredHeight(footer, available);
    place(footer, m, height - m - footerHeight, available, footerHeight);

    int bodyHeight = Math.max(40, height - m - footerHeight - gap - y);
    int main = available - (wide ? SIDE + gap : 0);
    var padding = Insets.all(gap);
    int inner = main - padding.left() - padding.right();
    int maximum = draft.slots().size() == 5 || draft.slots().size() == 6 ? 3 : 4;
    int count =
        Math.max(
            1,
            Math.min(Math.min(maximum, draft.slots().size()), (inner + gap) / (CARD_MIN_WIDTH + gap)));
    Grid grid = new Grid(count, gap);
    for (int i = 0; i < draft.slots().size(); i++) grid.add(card(i));
    cards = new ScrollView(0);
    cards.add(new Panel(grid, padding).setSurface(SurfaceVariant.PLAIN));
    place(cards, m, y, main, bodyHeight);
    if (wide) {
      editing = false;
      place(editorPanel(), width - m - SIDE, y, SIDE, bodyHeight);
    }

    layoutRoot(theme());
    cards.setScrollOffset(scroll);
    updateStatus();
    if (wide) refreshResults();
    else if (editing) openEditorModal();
    restoreFocus(previousFocus);
  }

  private UiComponent header() {
    Row row = new Row(gap());
    row.add(new Label(tr("screen.heading")).setOverflow(UiText.Overflow.ELLIPSIS, 1));
    row.add(Spacer.flex());
    row.add(new InfoBox(tr("screen.help"), tr("message.start")));
    return new Panel(row).setSurface(SurfaceVariant.TITLE_PLATE);
  }

  private Row actions(boolean wide) {
    Row actions = new Row(gap());
    boolean ready = service.snapshot() != null;
    generateButton = actions.add(button(tr("action.generate"), () -> generate(-1, false)));
    generateButton.tooltip(tr(ready ? "action.generate.tooltip" : "message.wait_index"));
    randomButton = actions.add(button(tr("action.random"), () -> generate(-1, true)));
    randomButton.tooltip(tr(ready ? "action.random.tooltip" : "message.wait_index"));
    // The wide layout always shows the editor beside the cards.
    if (!wide) actions.add(button(tr("action.edit_selected"), this::showSearch));
    actions.add(button(tr("action.filters"), this::filters));
    if (creative()) {
      var take = actions.add(button(tr("action.take_all"), this::takeAll));
      take.setEnabled(draft.slots().stream().anyMatch(s -> !stack(s.block()).isEmpty()));
      take.tooltip(tr("action.take_all.tooltip"), tr("action.take_all.tooltip_order"));
    }
    return actions;
  }

  private Row options() {
    Row options = new Row(theme().tokens().largeGap());
    options.add(
        labeled(
            tr("options.harmony"),
            new Select<>(
                Arrays.stream(Harmony.values())
                    .map(h -> new Select.Option<>(h, tr(key("harmony", h))))
                    .toList(),
                draft.harmony(),
                h -> {
                  draft = draft.withHarmony(h);
                  save();
                })));
    options.add(
        labeled(
            tr("options.variation"),
            new Select<>(
                Arrays.stream(Variation.values())
                    .map(v -> new Select.Option<>(v, tr(key("variation", v))))
                    .toList(),
                draft.variation(),
                v -> {
                  draft = draft.withVariation(v);
                  save();
                })));
    options.add(
        labeled(
            tr("options.priority"),
            new Select<>(
                Arrays.stream(Priority.values())
                    .map(p -> new Select.Option<>(p, tr(key("priority", p))))
                    .toList(),
                draft.priority(),
                p -> {
                  draft = draft.withPriority(p);
                  save();
                })));
    var slots =
        options.add(
            Stepper.ofRange(
                tr("options.slots"),
                2,
                8,
                1,
                draft.slots().size(),
                n -> text(String.valueOf(n)),
                this::resize));
    slots.tooltip(tr("options.slots.tooltip"));
    return options;
  }

  private Row labeled(Component label, UiComponent control) {
    Row row = new Row(gap());
    row.add(new Label(label));
    row.add(control);
    return row;
  }

  private UiComponent footer(int available) {
    Row row = new Row(gap());
    var status = service.status();
    boolean working =
        status.state() != PaletteService.State.READY
            && status.state() != PaletteService.State.FAILED;
    var rebuild =
        button(
            tr("action.rebuild"),
            () -> {
              service.rebuild();
              toastHost().info(tr("message.rebuilding"));
            });
    rebuild.tooltip(tr("action.rebuild.tooltip"));
    int reserved =
        rebuild.measureNatural(font, theme(), available, height).width()
            + gap()
            + (working ? PROGRESS_WIDTH + gap() : 0);
    statusLabel = row.add(new Label(text("")).setOverflow(UiText.Overflow.ELLIPSIS, 1));
    statusLabel.setPreferredSize(Math.max(0, available - reserved), null);
    progress = null;
    if (working) {
      progress = row.add(new ProgressBar(0, 1, 0).setPercentage(true));
      progress.setPreferredSize(PROGRESS_WIDTH, null);
    }
    row.add(rebuild);
    return row;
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
    } else if (previous instanceof Stepper) {
      components.stream()
          .filter(c -> c instanceof Stepper)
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
    editing = open && width < WIDE;
    rebuild();
  }

  private void toggleBlock(int index) {
    selected = index;
    var slot = draft.slots().get(index);
    if (slot.block() == null) return;
    setSlot(
        index, new Slot(slot.block(), slot.lock() == Lock.BLOCK ? Lock.NONE : Lock.BLOCK, null));
  }

  private UiComponent card(int index) {
    var slot = draft.slots().get(index);
    var profile = profile(slot);
    Column content = new Column(gap());
    Row heading = content.add(new Row(gap()));
    heading.add(new Label(tr("slot.title", index + 1)));
    heading.add(Spacer.flex());
    var lock =
        heading.add(
            new IconButton(
                tr(slot.lock() == Lock.BLOCK ? "lock.release" : "lock.keep"),
                slot.lock() == Lock.BLOCK ? UiIcons.LOCK_CLOSED : UiIcons.LOCK_OPEN,
                () -> toggleBlock(index)));
    lock.setSelected(slot.lock() == Lock.BLOCK);
    lock.setEnabled(slot.block() != null);
    lock.setPreferredSize(22, 22);
    lock.tooltip(
        tr(
            slot.block() == null
                ? "lock.empty.tooltip"
                : slot.lock() == Lock.BLOCK
                    ? "lock.release.tooltip"
                    : slot.lock() == Lock.COLOR
                        ? "lock.replace_color.tooltip"
                        : "lock.keep.tooltip"));
    Row preview = content.add(new Row(0, Alignment.CENTER, Alignment.CENTER));
    preview.add(new ItemPreview(stack(slot.block()), 48));
    var name =
        content.add(new Label(text(slotName(slot))).setOverflow(UiText.Overflow.ELLIPSIS, 1));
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
                      toastHost().info(tr("message.color_locked"));
                      setSlot(index, new Slot(slot.block(), Lock.COLOR, swatch.rgb()));
                      if (width < WIDE) {
                        editing = true;
                        openEditorModal();
                      }
                    }));
        chip.setPreferredSize(20, 20);
        chip.tooltip(
            text(String.format("#%06X · %.1f%%", swatch.rgb(), 100 * swatch.weight())),
            tr("swatch.tooltip"));
      }
    Row state = content.add(new Row(gap()));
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
                    toastHost().info(tr("message.target_locked"));
                    setSlot(index, new Slot(slot.block(), Lock.COLOR, aimed));
                  }));
      chip.setPreferredSize(14, 14);
      chip.tooltip(tr("target.tooltip", hex(aimed)), tr("target.tooltip_hint"));
    }
    state.add(new Label(lockLabel(slot)));
    var entry = slot.block() == null ? null : service.inspect(slot.block());
    Component problem =
        entry == null && slot.block() != null || entry != null && !entry.eligible()
            ? tr("slot.unavailable")
            : entry != null && !draft.filters().accepts(entry)
                ? tr("slot.outside_filters")
                : text("");
    var note = content.add(warning(problem).setOverflow(UiText.Overflow.ELLIPSIS, 1));
    note.setPreferredSize(null, 12);
    note.tooltip(problem);
    var card = new SelectableCard(content, selected == index, () -> select(index, true));
    card.tooltip(
        text(slotName(slot)),
        slot.block() == null ? tr("slot.empty") : text(slot.block()),
        tr("slot.edit_hint", lockLabel(slot)));
    return card;
  }

  private UiComponent editorPanel() {
    var slot = draft.slots().get(selected);
    var profile = profile(slot);
    int gap = gap();
    Column content = new Column(gap);
    content.add(
        new Label(tr("slot.title_named", selected + 1, slotName(slot)))
            .setOverflow(UiText.Overflow.ELLIPSIS, 1));
    if (slot.block() != null) {
      var id = content.add(muted(text(slot.block())).setOverflow(UiText.Overflow.ELLIPSIS, 1));
      id.tooltip(text(slot.block()));
    }
    content.add(new Divider());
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
        muted(
                tr(
                    switch (slot.lock()) {
                      case NONE -> "editor.state.free";
                      case BLOCK -> "editor.state.block";
                      case COLOR -> "editor.state.color";
                    }))
            .setOverflow(UiText.Overflow.WRAP, 2));
    if (slot.lock() == Lock.COLOR) {
      Row target = content.add(new Row(gap));
      var chip =
          target.add(new ColorSwatch(slot.color(), true, () -> pickColor(selected, slot.color())));
      chip.setPreferredSize(18, 18);
      target.add(new Label(tr("editor.target", hex(slot.color()))));
    }
    var entry = slot.block() == null ? null : service.inspect(slot.block());
    if (entry != null && !draft.filters().accepts(entry))
      content.add(warning(tr("editor.outside_filters")).setOverflow(UiText.Overflow.WRAP, 2));
    content.add(new Divider());
    Grid refs = content.add(new Grid(2, gap));
    refs.add(button(tr("editor.held"), this::fromHand)).tooltip(tr("editor.held.tooltip"));
    refs.add(button(tr("editor.looked_at"), this::fromTarget))
        .tooltip(tr("editor.looked_at.tooltip"));
    content.add(
        button(
            tr("editor.edit_color"),
            () ->
                pickColor(
                    selected,
                    slot.color() != null
                        ? slot.color()
                        : profile == null ? 0x808080 : profile.dominant())));
    Grid actions = content.add(new Grid(2, gap));
    var regenerate = actions.add(button(tr("editor.regenerate"), () -> generate(selected, false)));
    // Disabled controls still show their tooltip, which explains how to enable them.
    regenerate.setEnabled(slot.lock() != Lock.BLOCK);
    regenerate.tooltip(
        tr(slot.lock() == Lock.BLOCK ? "editor.regenerate.locked" : "editor.regenerate.tooltip"));
    actions.add(button(tr("editor.clear"), () -> setSlot(selected, Slot.empty())));
    content.add(new Divider());
    searchPanel(content);
    var scroll = new ScrollView(0).setSurface(SurfaceVariant.PLAIN);
    scroll.add(content);
    return new Panel(scroll);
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
                closeButton(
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

  private void searchPanel(Column panel) {
    panel.add(new Label(tr("search.title")));
    var search = panel.add(new SearchField(tr("search.hint")));
    search.setValue(query);
    search.setResponder(
        value -> {
          query = value;
          alternatives = false;
          refreshResults();
        });
    var toggle =
        panel.add(
            button(
                tr(alternatives ? "search.showing_alternatives" : "search.show_alternatives"),
                () -> {
                  alternatives = !alternatives;
                  refreshResults();
                }));
    toggle.tooltip(tr("search.alternatives.tooltip"));
    results = panel.add(new ScrollView(3));
    results.setPreferredSize(null, 160);
  }

  private void showSearch() {
    if (width >= WIDE) {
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
      target.add(muted(tr("search.not_ready")));
      relayoutResults();
      return;
    }
    long serial = ++searchSerial;
    int targetSlot = selected;
    Filters activeFilters = draft.filters();
    if (alternatives) {
      var slot = draft.slots().get(selected);
      target.add(muted(tr("search.finding")));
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
                              target.add(muted(tr("search.cancelled")));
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
    if (count == 0) target.add(muted(tr("search.empty")));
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
      toastHost().warning(tr("message.no_profile"));
      return;
    }
    if (!draft.filters().accepts(entry)) {
      toastHost().warning(tr("message.filtered"));
      return;
    }
    setSlot(selected, new Slot(id, Lock.BLOCK, null));
  }

  private void fromHand() {
    var player = Minecraft.getInstance().player;
    if (player == null) return;
    if (player.getMainHandItem().getItem() instanceof BlockItem item)
      choose(BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString());
    else toastHost().warning(tr("message.hold_block"));
  }

  private void fromTarget() {
    var mc = Minecraft.getInstance();
    if (mc.level != null && mc.hitResult instanceof BlockHitResult hit)
      choose(
          BuiltInRegistries.BLOCK
              .getKey(mc.level.getBlockState(hit.getBlockPos()).getBlock())
              .toString());
    else toastHost().warning(tr("message.look_at_block"));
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
      toastHost().warning(tr("message.creative_only"));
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
    if (taken == 0) toastHost().warning(tr("message.nothing_taken"));
    else
      toastHost().success(tr(taken == 1 ? "message.taken_one" : "message.taken_many", taken));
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

  private void resize(int count) {
    if (count < 2 || count > 8 || count == draft.slots().size()) return;
    try {
      draft = draft.resize(count);
      selected = Math.min(selected, count - 1);
      save();
    } catch (IllegalArgumentException e) {
      toastHost().warning(tr("message.unlock_trailing"));
    }
    // Also restores the stepper when the resize was refused.
    rebuild();
  }

  private void pickColor(int index, int initial) {
    boolean returnToEditor = editing;
    editing = false;
    var scroll = new ScrollView(0).setSurface(SurfaceVariant.PLAIN);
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
    int gap = gap();
    Column content = new Column(gap);
    var selectedTypes = EnumSet.noneOf(BlockType.class);
    selectedTypes.addAll(draft.filters().allowedTypes());
    content.add(new Label(tr("filters.namespaces")).setOverflow(UiText.Overflow.WRAP, 2));
    var namespaces = content.add(new TextField());
    namespaces.setValue(String.join(",", new TreeSet<>(draft.filters().namespaces())));
    content.add(new Label(tr("filters.ignored")).setOverflow(UiText.Overflow.WRAP, 2));
    var ignored = content.add(new TextField());
    ignored.setMaxLength(16000);
    ignored.setValue(String.join(",", new TreeSet<>(draft.filters().ignored())));
    content.add(new Divider());
    Row typesHeading = content.add(new Row(gap));
    typesHeading.add(new Label(tr("filters.types")));
    typesHeading.add(Spacer.flex());
    var totals = typesHeading.add(muted(text("")));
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
    Row presets = content.add(new Row(gap));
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
    Row groups = content.add(new Row(gap));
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
      Row row = content.add(new Row(gap));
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
      row.add(Spacer.flex());
      counts.put(type, row.add(muted(text(""))));
    }
    Column footer = new Column(gap);
    footer.add(new Divider());
    var feedback = footer.add(warning(text("")).setOverflow(UiText.Overflow.WRAP, 2));
    Row actions = footer.add(new Row(gap, Alignment.END, Alignment.CENTER));
    actions.add(button(tr("common.cancel"), this::closeModal));
    actions.add(
        button(
            tr("common.apply"),
            () -> {
              var ns = csv(namespaces.value());
              var skip = csv(ignored.value());
              if (ns.stream().anyMatch(n -> !n.matches("[a-z0-9_.-]+"))
                  || skip.stream()
                      .anyMatch(id -> ResourceLocation.tryParse(id) == null || !id.contains(":"))) {
                feedback.setText(tr("filters.invalid"));
                return;
              }
              draft = draft.withFilters(new Filters(ns, skip, selectedTypes));
              save();
              closeModal();
              rebuild();
            }));
    namespaces.setResponder(value -> update.run());
    ignored.setResponder(value -> update.run());
    update.run();
    var scroll = new ScrollView(0).setSurface(SurfaceVariant.PLAIN);
    scroll.add(content);
    Column body = new Column(0);
    body.add(scroll);
    body.add(footer);
    var modal =
        new Modal(tr("filters.title"), body, 370, Math.max(180, Math.min(490, height - 24)))
            .setHeaderAction(closeButton(this::closeModal));
    showModal(modal);
    // Apply and Cancel stay visible: the form scrolls in whatever height the modal leaves.
    int inner = body.bounds().height();
    scroll.setPreferredSize(
        null, Math.max(40, inner - measuredHeight(footer, body.bounds().width())));
    modal.layoutInScreen(font, theme(), width, height);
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
      toastHost().warning(tr("message.wait_index"));
      return;
    }
    Draft input =
        random ? draft.withSlots(Collections.nCopies(draft.slots().size(), Slot.empty())) : draft;
    long serial = ++requestSerial;
    busy = true;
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
                            toastHost().error(tr("message.cancelled"));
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
                          if (!result.issues().isEmpty())
                            toastHost().warning(describe(result.issues()));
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
    if (editing && modal() == null && width < WIDE) openEditorModal();
    updateStatus();
  }

  private void updateStatus() {
    if (statusLabel == null) return;
    var status = service.status();
    var line =
        tr(
            status.warm() ? "status.line_cached" : "status.line",
            tr(key("state", status.state())),
            status.complete(),
            status.total(),
            status.detail());
    statusLabel.setText(line);
    statusLabel.tooltip(line);
    if (progress != null)
      progress
          .setRange(0, Math.max(1, status.total()))
          .setValue(Math.min(status.complete(), Math.max(1, status.total())));
    boolean ready = service.snapshot() != null;
    if (generateButton != null) generateButton.setEnabled(ready && !busy);
    if (randomButton != null) randomButton.setEnabled(ready && !busy);
  }

  @Override
  public void removed() {
    requestSerial++;
    service.setDraft(draft);
    super.removed();
  }
}

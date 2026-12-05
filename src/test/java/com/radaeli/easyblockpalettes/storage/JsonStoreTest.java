package com.radaeli.easyblockpalettes.storage;

import static com.radaeli.easyblockpalettes.domain.Palette.*;
import static org.junit.Assert.*;

import java.nio.file.*;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class JsonStoreTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  private Snapshot fixture() {
    return new Snapshot(
        2,
        "fingerprint",
        Map.of(
            "a:b",
            new Entry("a:b", new Profile("a:b", List.of(new Swatch(0x123456, 1))), null),
            "a:c",
            new Entry("a:c", null, "NO_QUADS")));
  }

  @Test
  public void warmCacheHasFreshGeneration() throws Exception {
    var store = new JsonStore(temp.getRoot().toPath());
    store.save(fixture(), Map.of());
    var cached = store.load("fingerprint", 8, Set.of("a:b", "a:c")).orElseThrow();
    assertEquals(8, cached.generation());
    assertEquals(fixture().catalog(), cached.catalog());
  }

  @Test
  public void incompatibleOrCorruptCacheRebuilds() throws Exception {
    var root = temp.getRoot().toPath();
    var store = new JsonStore(root);
    store.save(fixture(), Map.of());
    assertTrue(store.load("changed", 3, Set.of("a:b", "a:c")).isEmpty());
    assertTrue(store.load("fingerprint", 3, Set.of("a:b")).isEmpty());
    Files.writeString(root.resolve("index.json.gz"), "corruption");
    assertTrue(store.load("fingerprint", 3, Set.of("a:b", "a:c")).isEmpty());
  }

  @Test
  public void draftRetainsMissingReferences() throws Exception {
    var store = new JsonStore(temp.getRoot().toPath());
    var d = Draft.initial().withSlot(3, new Slot("absent:block", Lock.COLOR, 0x123456));
    store.saveDraft(d);
    assertEquals(d, store.loadDraft());
    assertTrue(store.load("anything", 1, Set.of()).isEmpty());
  }

  @Test
  public void corruptDraftUsesEmptyDefault() throws Exception {
    var root = temp.getRoot().toPath();
    Files.writeString(root.resolve("draft.json"), "broken");
    assertEquals(Draft.initial(), new JsonStore(root).loadDraft());
  }

  @Test
  public void oldDraftWithoutTypesMigratesWithoutLosingReferences() throws Exception {
    var root = temp.getRoot().toPath();
    var draft = Draft.initial().withSlot(1, new Slot("minecraft:oak_stairs", Lock.BLOCK, null));
    var json =
        com.google.gson.JsonParser.parseString(JsonStore.GSON.toJson(draft)).getAsJsonObject();
    json.getAsJsonObject("filters").remove("allowedTypes");
    Files.writeString(root.resolve("draft.json"), json.toString());
    var loaded = new JsonStore(root).loadDraft();
    assertEquals(draft.slots(), loaded.slots());
    assertEquals(Filters.all(), loaded.filters());
  }

  @Test
  public void oldDraftWithoutVariationOrPriorityKeepsPreviousBehavior() throws Exception {
    var root = temp.getRoot().toPath();
    var draft = Draft.initial().withHarmony(Harmony.TRIADIC);
    var json =
        com.google.gson.JsonParser.parseString(JsonStore.GSON.toJson(draft)).getAsJsonObject();
    json.remove("variation");
    json.remove("priority");
    Files.writeString(root.resolve("draft.json"), json.toString());
    var loaded = new JsonStore(root).loadDraft();
    assertEquals(draft, loaded);
    assertEquals(Variation.FREE, loaded.variation());
    assertEquals(Priority.BALANCED, loaded.priority());
  }

  @Test
  public void variationAndPrioritySurvivePersistence() throws Exception {
    var store = new JsonStore(temp.getRoot().toPath());
    var draft = Draft.initial().withVariation(Variation.STRICT).withPriority(Priority.PREDOMINANT);
    store.saveDraft(draft);
    assertEquals(draft, store.loadDraft());
  }

  @Test
  public void emptyTypeSelectionSurvivesPersistence() throws Exception {
    var store = new JsonStore(temp.getRoot().toPath());
    var draft =
        new Draft(
            Draft.initial().slots(), Harmony.SIMILAR, new Filters(Set.of(), Set.of(), Set.of()));
    store.saveDraft(draft);
    assertTrue(store.loadDraft().filters().allowedTypes().isEmpty());
  }

  @Test
  public void previousCacheSchemaIsRebuilt() throws Exception {
    var root = temp.getRoot().toPath();
    var store = new JsonStore(root);
    store.save(fixture(), Map.of());
    var manifest =
        com.google.gson.JsonParser.parseString(Files.readString(root.resolve("manifest.json")))
            .getAsJsonObject();
    manifest.addProperty("schema", 1);
    Files.writeString(root.resolve("manifest.json"), manifest.toString());
    assertTrue(store.load("fingerprint", 1, Set.of("a:b", "a:c")).isEmpty());
  }
}

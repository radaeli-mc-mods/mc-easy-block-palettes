package com.radaeli.easyblockpalettes.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.radaeli.easyblockpalettes.domain.Palette.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Atomic, bounded, checksummed persistence. Cache and user draft have independent lifetimes. */
public final class JsonStore {
  public static final int SCHEMA = 2;
  public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
  private final Path directory;

  public JsonStore(Path directory) {
    this.directory = directory;
  }

  public record Cache(Snapshot snapshot, Map<String, Map<Integer, Double>> sprites) {}

  private record Manifest(int schema, String fingerprint, String checksum, int count) {}

  public static String hash(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  public Optional<Snapshot> load(String fingerprint, long generation, Set<String> ids) {
    try {
      Manifest manifest =
          GSON.fromJson(Files.readString(directory.resolve("manifest.json")), Manifest.class);
      if (manifest.schema != SCHEMA || !fingerprint.equals(manifest.fingerprint))
        return Optional.empty();
      if (Files.size(directory.resolve("index.json.gz")) > 128L * 1024 * 1024)
        return Optional.empty();
      byte[] bytes = Files.readAllBytes(directory.resolve("index.json.gz"));
      if (!hash(bytes).equals(manifest.checksum)) return Optional.empty();
      byte[] json;
      try (var gzip = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
        json = gzip.readNBytes(128 * 1024 * 1024 + 1);
      }
      if (json.length > 128 * 1024 * 1024) return Optional.empty();
      Cache cache = GSON.fromJson(new String(json, StandardCharsets.UTF_8), Cache.class);
      var snapshot = cache.snapshot;
      if (!fingerprint.equals(snapshot.fingerprint())
          || snapshot.catalog().size() != manifest.count
          || !snapshot.catalog().keySet().equals(ids)) return Optional.empty();
      // Gson invokes record constructors, validating weights, outcomes and immutable collections.
      for (var entry : snapshot.catalog().entrySet())
        if (!entry.getKey().equals(entry.getValue().id())
            || entry.getValue().profile() != null
                && !entry.getKey().equals(entry.getValue().profile().id())) return Optional.empty();
      return Optional.of(new Snapshot(generation, fingerprint, snapshot.catalog()));
    } catch (IOException | RuntimeException error) {
      return Optional.empty();
    }
  }

  public void save(Snapshot snapshot, Map<String, Map<Integer, Double>> sprites)
      throws IOException {
    var output = new ByteArrayOutputStream();
    try (var gzip = new GZIPOutputStream(output)) {
      gzip.write(GSON.toJson(new Cache(snapshot, sprites)).getBytes(StandardCharsets.UTF_8));
    }
    byte[] bytes = output.toByteArray();
    atomic(directory.resolve("index.json.gz"), bytes);
    atomic(
        directory.resolve("manifest.json"),
        GSON.toJson(
                new Manifest(
                    SCHEMA, snapshot.fingerprint(), hash(bytes), snapshot.catalog().size()))
            .getBytes(StandardCharsets.UTF_8));
  }

  public Draft loadDraft() {
    try {
      return Optional.ofNullable(
              GSON.fromJson(Files.readString(directory.resolve("draft.json")), Draft.class))
          .orElseGet(Draft::initial);
    } catch (IOException | RuntimeException error) {
      return Draft.initial();
    }
  }

  public void saveDraft(Draft draft) throws IOException {
    atomic(directory.resolve("draft.json"), GSON.toJson(draft).getBytes(StandardCharsets.UTF_8));
  }

  public void export(String filename, Object value) throws IOException {
    atomic(directory.resolve(filename), GSON.toJson(value).getBytes(StandardCharsets.UTF_8));
  }

  public Path directory() {
    return directory;
  }

  public static void atomic(Path path, byte[] data) throws IOException {
    Files.createDirectories(path.getParent());
    Path temp = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
    try {
      Files.write(temp, data);
      try {
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}

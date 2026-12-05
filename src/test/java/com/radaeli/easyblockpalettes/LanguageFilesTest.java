package com.radaeli.easyblockpalettes;

import static org.junit.Assert.*;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.radaeli.easyblockpalettes.domain.Palette.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.Test;

public class LanguageFilesTest {
  private static final String PREFIX = "easy_block_palettes.";
  private static final Path LANG = Path.of("src/main/resources/assets/easy_block_palettes/lang");

  private static Map<String, String> load(String name) throws IOException {
    return new Gson()
        .fromJson(
            Files.readString(LANG.resolve(name + ".json"), StandardCharsets.UTF_8),
            new TypeToken<Map<String, String>>() {}.getType());
  }

  private static long placeholders(String value) {
    return Pattern.compile("%s").matcher(value).results().count();
  }

  @Test
  public void translationsHaveTheSameKeysAndPlaceholders() throws IOException {
    var english = load("en_us");
    var portuguese = load("pt_br");
    assertEquals(english.keySet(), portuguese.keySet());
    english.forEach(
        (key, value) -> assertEquals(key, placeholders(value), placeholders(portuguese.get(key))));
  }

  @Test
  public void everyEnumShownInTheEditorIsTranslated() throws IOException {
    var keys = load("en_us").keySet();
    var enums =
        Map.<String, Enum<?>[]>of(
            "harmony", Harmony.values(),
            "variation", Variation.values(),
            "priority", Priority.values(),
            "type", BlockType.values());
    enums.forEach(
        (prefix, values) -> {
          for (var value : values) {
            String key = PREFIX + prefix + "." + value.name().toLowerCase(Locale.ROOT);
            assertTrue(key, keys.contains(key));
          }
        });
  }

  @Test
  public void literalKeysUsedByTheClientExist() throws IOException {
    var keys = load("en_us").keySet();
    var call = Pattern.compile("(?:\\btr|\\bdetail)\\(\\s*\"([a-z_.]+)\"");
    try (var files = Files.walk(Path.of("src/main/java/com/radaeli/easyblockpalettes/client"))) {
      for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
        boolean service = file.endsWith("PaletteService.java");
        var matcher = call.matcher(Files.readString(file));
        while (matcher.find()) {
          String key = PREFIX + (service ? "status." : "") + matcher.group(1);
          assertTrue(key, keys.contains(key));
        }
      }
    }
  }
}

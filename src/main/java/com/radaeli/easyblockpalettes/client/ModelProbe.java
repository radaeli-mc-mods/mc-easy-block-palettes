package com.radaeli.easyblockpalettes.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.radaeli.easyblockpalettes.domain.QuadSampler;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.*;

/** Called exclusively from the Minecraft thread, after reload overlay teardown. */
public final class ModelProbe {
  private final Map<String, QuadSampler.Image> sprites = new LinkedHashMap<>(16, .75f, true);
  private final Map<String, Map<Integer, Double>> regions = new TreeMap<>();
  private final Map<String, Map<String, String>> evidence = new HashMap<>();
  private long cachedPixels;
  private long hits;

  public Map<String, String> evidence(String id) {
    return Map.copyOf(evidence.getOrDefault(id, Map.of()));
  }

  public long spriteHits() {
    return hits;
  }

  public Map<String, Map<Integer, Double>> regions() {
    return Map.copyOf(regions);
  }

  public Map<Integer, Double> inspect(String id) {
    var mc = Minecraft.getInstance();
    var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
    var stack = new ItemStack(block.asItem());
    var details = new TreeMap<String, String>();
    evidence.put(id, details);
    details.put("namespace", ResourceLocation.parse(id).getNamespace());
    details.put("representation", "default ItemStack, GUI");
    details.put("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
    if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem))
      throw new IllegalArgumentException("NO_BLOCK_ITEM");
    var a = quads(stack, 0, false);
    var b = quads(stack, 137, false);
    var c = quads(stack, 0, true);
    if (a.isEmpty()) throw new IllegalArgumentException("NO_QUADS");
    if (!a.keySet().equals(b.keySet()) || !a.keySet().equals(c.keySet()))
      throw new IllegalArgumentException("UNSTABLE_MODEL");
    var histogram = new TreeMap<Integer, Double>();
    details.put("quadCount", Integer.toString(a.size()));
    var spriteNames = new TreeSet<String>();
    int tinted = 0;
    for (var entry : a.entrySet()) {
      BakedQuad quad = entry.getValue();
      int tint = 0xffffff;
      if (quad.isTinted()) {
        tinted++;
        tint = mc.getItemColors().getColor(stack, quad.getTintIndex());
        int other = mc.getItemColors().getColor(stack.copy(), quad.getTintIndex());
        if (tint == -1) throw new IllegalArgumentException("UNRESOLVED_TINT");
        if (tint != other) throw new IllegalArgumentException("UNSTABLE_TINT");
        tint &= 0xffffff;
      }
      var sprite = quad.getSprite();
      var contents = sprite.contents();
      String name = contents.name().toString();
      spriteNames.add(name);
      details.put("sprites", String.join(",", spriteNames));
      if (contents.name().equals(MissingTextureAtlasSprite.getLocation()))
        throw new IllegalArgumentException("MISSING_TEXTURE");
      if (contents.metadata().getSection(AnimationMetadataSection.SERIALIZER).isPresent())
        throw new IllegalArgumentException("ANIMATED_TEXTURE");
      var image = sprites.get(name);
      if (image == null) {
        var nativeImage = contents.getOriginalImage();
        int w = contents.width(), h = contents.height();
        if ((long) w * h > 4_194_304) throw new IllegalArgumentException("SPRITE_TOO_LARGE");
        if (nativeImage.getWidth() != w || nativeImage.getHeight() != h)
          throw new IllegalArgumentException("ANIMATED_TEXTURE");
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++)
          for (int x = 0; x < w; x++) {
            int abgr = nativeImage.getPixelRGBA(x, y);
            pixels[y * w + x] = (abgr & 0xff00ff00) | (abgr >> 16 & 255) | (abgr & 255) << 16;
          }
        image = new QuadSampler.Image(w, h, pixels);
        while (cachedPixels + (long) w * h > 16_777_216 && !sprites.isEmpty()) {
          var oldest = sprites.entrySet().iterator();
          var evicted = oldest.next().getValue();
          cachedPixels -= (long) evicted.width() * evicted.height();
          oldest.remove();
        }
        sprites.put(name, image);
        cachedPixels += (long) w * h;
      } else hits++;
      int[] data = quad.getVertices();
      int stride = data.length / 4;
      var vertices = new QuadSampler.Vertex[4];
      for (int i = 0; i < 4; i++) {
        int n = i * stride;
        double
            u =
                (Float.intBitsToFloat(data[n + 4]) - sprite.getU0())
                    / (sprite.getU1() - sprite.getU0()),
            v =
                (Float.intBitsToFloat(data[n + 5]) - sprite.getV0())
                    / (sprite.getV1() - sprite.getV0());
        int packed = data[n + 3];
        if ((packed >>> 24) != 255) throw new IllegalArgumentException("PARTIAL_VERTEX_ALPHA");
        int rgb = (packed & 255) << 16 | (packed >> 8 & 255) << 8 | (packed >> 16 & 255);
        vertices[i] =
            new QuadSampler.Vertex(
                Float.intBitsToFloat(data[n]),
                Float.intBitsToFloat(data[n + 1]),
                Float.intBitsToFloat(data[n + 2]),
                u,
                v,
                rgb);
      }
      String key = entry.getKey() + ":" + tint;
      var sampled = regions.get(key);
      if (sampled == null) {
        sampled = Map.copyOf(QuadSampler.sample(vertices, image, tint));
        regions.put(key, sampled);
      }
      sampled.forEach((rgb, weight) -> histogram.merge(rgb, weight, Double::sum));
    }
    if (histogram.isEmpty()) throw new IllegalArgumentException("NO_OPAQUE_PIXELS");
    details.put("tintedQuads", Integer.toString(tinted));
    details.put("sampledColors", Integer.toString(histogram.size()));
    details.put("model", mc.getItemRenderer().getModel(stack, null, null, 0).getClass().getName());
    return histogram;
  }

  private Map<String, BakedQuad> quads(ItemStack stack, int seed, boolean liveContext) {
    var mc = Minecraft.getInstance();
    // Inspect the source too: an override may resolve to a static model with EMPTY overrides,
    // hiding the contextual decision that selected it.
    if (mc.getItemRenderer().getItemModelShaper().getItemModel(stack).getOverrides()
        != ItemOverrides.EMPTY) throw new IllegalArgumentException("CONTEXTUAL_OVERRIDES");
    BakedModel model =
        mc.getItemRenderer()
            .getModel(stack, liveContext ? mc.level : null, liveContext ? mc.player : null, seed);
    if (model == mc.getModelManager().getMissingModel())
      throw new IllegalArgumentException("MISSING_MODEL");
    // Overrides can depend on future world/entity state; the MVP refuses that uncertainty.
    if (model.getOverrides() != ItemOverrides.EMPTY)
      throw new IllegalArgumentException("CONTEXTUAL_OVERRIDES");
    model = model.applyTransform(ItemDisplayContext.GUI, new PoseStack(), false);
    var result = new TreeMap<String, BakedQuad>();
    if (model.isCustomRenderer()) throw new IllegalArgumentException("CUSTOM_RENDERER");
    for (var pass : model.getRenderPasses(stack, true)) {
      if (pass.isCustomRenderer()) throw new IllegalArgumentException("CUSTOM_RENDERER");
      if (pass.getRenderTypes(stack, true).isEmpty())
        throw new IllegalArgumentException("NO_RENDER_TYPES");
      // ItemRenderer.renderModelLists uses the three-argument getQuads, once per face and null.
      for (int face = 0; face < 7; face++)
        for (var quad :
            pass.getQuads(
                null,
                face == 6 ? null : Direction.values()[face],
                RandomSource.create(seed == 0 ? 42 : seed))) {
          String key =
              quad.getSprite().contents().name()
                  + ":"
                  + quad.getTintIndex()
                  + ":"
                  + Arrays.toString(quad.getVertices());
          result.putIfAbsent(key, quad);
          if (result.size() > 4096) throw new IllegalArgumentException("MODEL_TOO_COMPLEX");
        }
    }
    return result;
  }
}

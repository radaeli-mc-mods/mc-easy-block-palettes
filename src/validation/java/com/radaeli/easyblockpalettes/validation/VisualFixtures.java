package com.radaeli.easyblockpalettes.validation;

import net.minecraft.core.registries.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Opt-in development fixtures; excluded from normal builds. */
@EventBusSubscriber(
    modid = "easy_block_palettes",
    value = Dist.CLIENT,
    bus = EventBusSubscriber.Bus.MOD)
public final class VisualFixtures {
  private static final String[] NAMES = {
    "item_diff",
    "uv_partial",
    "tinted",
    "missing",
    "animated",
    "partial_alpha",
    "overrides",
    "unstable",
    "no_item"
  };

  private static ResourceLocation id(String name) {
    return ResourceLocation.fromNamespaceAndPath("easy_block_palettes", "fixture_" + name);
  }

  @SubscribeEvent
  public static void register(RegisterEvent event) {
    event.register(
        Registries.BLOCK,
        helper -> {
          for (String name : NAMES)
            helper.register(id(name), new Block(BlockBehaviour.Properties.of()));
        });
    event.register(
        Registries.ITEM,
        helper -> {
          for (String name : NAMES)
            if (!name.equals("no_item"))
              helper.register(
                  id(name),
                  new BlockItem(BuiltInRegistries.BLOCK.get(id(name)), new Item.Properties()));
        });
  }

  @SubscribeEvent
  public static void colors(RegisterColorHandlersEvent.Item event) {
    event.register(
        (stack, index) -> 0xff44aa66, BuiltInRegistries.BLOCK.get(id("tinted")).asItem());
  }

  @SubscribeEvent
  public static void unstable(
      net.neoforged.neoforge.client.event.ModelEvent.ModifyBakingResult event) {
    var key = net.minecraft.client.resources.model.ModelResourceLocation.inventory(id("unstable"));
    var original = event.getModels().get(key);
    event
        .getModels()
        .put(
            key,
            new net.neoforged.neoforge.client.model.BakedModelWrapper<
                net.minecraft.client.resources.model.BakedModel>(original) {
              private int calls;

              @Override
              public net.minecraft.client.resources.model.BakedModel applyTransform(
                  ItemDisplayContext context,
                  com.mojang.blaze3d.vertex.PoseStack pose,
                  boolean left) {
                original.applyTransform(context, pose, left);
                return this;
              }

              @Override
              public java.util.List<net.minecraft.client.resources.model.BakedModel>
                  getRenderPasses(ItemStack stack, boolean fabulous) {
                return java.util.List.of(this);
              }

              @Override
              public java.util.List<net.minecraft.client.renderer.block.model.BakedQuad> getQuads(
                  net.minecraft.world.level.block.state.BlockState state,
                  net.minecraft.core.Direction side,
                  net.minecraft.util.RandomSource random) {
                return ++calls % 2 == 0
                    ? original.getQuads(state, side, random)
                    : java.util.List.of();
              }
            });
  }
}

package com.radaeli.easyblockpalettes.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

public final class ClientBootstrap {
  private static final KeyMapping OPEN =
      new KeyMapping(
          "key.easy_block_palettes.open",
          KeyConflictContext.IN_GAME,
          InputConstants.Type.KEYSYM,
          GLFW.GLFW_KEY_K,
          "key.categories.easy_block_palettes");

  private ClientBootstrap() {}

  public static void register(IEventBus mod, IEventBus game) {
    game.addListener((RenderFrameEvent.Post e) -> PaletteService.INSTANCE.frame());
    mod.addListener((RegisterKeyMappingsEvent e) -> e.register(OPEN));
    mod.addListener((ModelEvent.BakingCompleted e) -> PaletteService.INSTANCE.baked());
    mod.addListener(
        (RegisterClientReloadListenersEvent e) ->
            e.registerReloadListener(
                (barrier, manager, prepareProfiler, applyProfiler, prepare, apply) -> {
                  long token = PaletteService.INSTANCE.invalidate();
                  return CompletableFuture.runAsync(() -> {}, prepare)
                      .thenCompose(barrier::wait)
                      .thenRunAsync(() -> PaletteService.INSTANCE.applied(token), apply);
                }));
    game.addListener(
        (ClientTickEvent.Post e) -> {
          PaletteService.INSTANCE.tick();
          var mc = Minecraft.getInstance();
          while (OPEN.consumeClick())
            if (mc.player != null && mc.screen == null) mc.setScreen(new PaletteScreen());
        });
    game.addListener(
        (RegisterClientCommandsEvent e) ->
            e.getDispatcher()
                .register(
                    Commands.literal("ebp")
                        .executes(
                            c -> {
                              Minecraft.getInstance().setScreen(new PaletteScreen());
                              return 1;
                            })
                        .then(
                            Commands.literal("status")
                                .executes(
                                    c -> {
                                      var status = PaletteService.INSTANCE.status();
                                      c.getSource()
                                          .sendSuccess(
                                              () ->
                                                  Component.translatable(
                                                      "easy_block_palettes.command.status",
                                                      status.state().name(),
                                                      status.complete(),
                                                      status.total(),
                                                      status.generation(),
                                                      status.detail()),
                                              false);
                                      return 1;
                                    }))
                        .then(
                            Commands.literal("inspect")
                                .then(
                                    Commands.argument("block", StringArgumentType.string())
                                        .suggests(
                                            (c, b) -> {
                                              var s = PaletteService.INSTANCE.snapshot();
                                              if (s != null)
                                                s.catalog().keySet().stream()
                                                    .filter(id -> id.startsWith(b.getRemaining()))
                                                    .forEach(b::suggest);
                                              return b.buildFuture();
                                            })
                                        .executes(
                                            c -> {
                                              var entry =
                                                  PaletteService.INSTANCE.inspect(
                                                      StringArgumentType.getString(c, "block"));
                                              c.getSource()
                                                  .sendSuccess(
                                                      () ->
                                                          Component.literal(String.valueOf(entry)),
                                                      false);
                                              return 1;
                                            })))
                        .then(
                            Commands.literal("rebuild")
                                .executes(
                                    c -> {
                                      PaletteService.INSTANCE.rebuild();
                                      return 1;
                                    }))
                        .then(
                            Commands.literal("export")
                                .executes(
                                    c -> {
                                      PaletteService.INSTANCE
                                          .export()
                                          .whenComplete(
                                              (path, error) ->
                                                  Minecraft.getInstance()
                                                      .execute(
                                                          () ->
                                                              c.getSource()
                                                                  .sendSuccess(
                                                                      () ->
                                                                          error == null
                                                                              ? Component
                                                                                  .translatable(
                                                                                      "easy_block_palettes.command.exported",
                                                                                      path)
                                                                              : Component
                                                                                  .translatable(
                                                                                      "easy_block_palettes.command.export_failed",
                                                                                      error
                                                                                          .getMessage()),
                                                                      false)));
                                      return 1;
                                    }))));
  }
}

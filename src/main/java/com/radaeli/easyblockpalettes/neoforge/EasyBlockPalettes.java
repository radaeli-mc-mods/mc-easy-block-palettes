package com.radaeli.easyblockpalettes.neoforge;

import com.radaeli.easyblockpalettes.client.ClientBootstrap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Entry point for Easy Block Palettes. */
@Mod(value = EasyBlockPalettes.MOD_ID, dist = Dist.CLIENT)
public final class EasyBlockPalettes {
  public static final String MOD_ID = "easy_block_palettes";
  private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

  public EasyBlockPalettes(IEventBus modBus) {
    ClientBootstrap.register(modBus, NeoForge.EVENT_BUS);
    LOGGER.info("{} initialized on NeoForge", MOD_ID);
  }
}

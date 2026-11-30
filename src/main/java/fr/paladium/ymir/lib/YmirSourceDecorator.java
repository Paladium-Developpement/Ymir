package fr.paladium.ymir.lib;

import lombok.NonNull;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

@FunctionalInterface
public interface YmirSourceDecorator {

	public void decorate(final int chunkX, final int chunkZ, final @NonNull ExtendedBlockStorage[] storages);

}
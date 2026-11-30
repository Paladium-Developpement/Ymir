package fr.paladium.ymir.internal.world.source;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cpw.mods.fml.relauncher.ReflectionHelper;
import fr.paladium.ymir.internal.world.YmirBlockIdRegistry;
import fr.paladium.ymir.internal.world.region.YmirRegionCache;
import fr.paladium.ymir.lib.YmirBlockRotationRegistry;
import fr.paladium.ymir.lib.YmirWorldRotation;
import fr.paladium.ymir.lib.YmirWorldSource;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class YmirSourceReader {

	private static final YmirSourceReader INSTANCE = new YmirSourceReader();

	private final int[][] sources = new int[4][4096];
	private final Field tickRefCount = ReflectionHelper.findField(ExtendedBlockStorage.class, "field_76683_c", "tickRefCount");
	private final Field blockRefCount = ReflectionHelper.findField(ExtendedBlockStorage.class, "field_76682_b", "blockRefCount");
	private final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
		final Thread thread = new Thread(runnable, "Ymir/Source");
		thread.setDaemon(true);
		return thread;
	});

	private int[] blockFlags;

	private YmirSourceReader() {
		for (final YmirWorldRotation rotation : YmirWorldRotation.values()) {
			for (int index = 0; index < 4096; index++) {
				final int localX = index & 15;
				final int localZ = index >> 4 & 15;
				this.sources[rotation.getQuarters()][index & ~255 | (rotation.rotateZ(localX, localZ) & 15) << 4 | rotation.rotateX(localX, localZ) & 15] = index;
			}
		}
	}

	public static YmirSourceReader inst() {
		return YmirSourceReader.INSTANCE;
	}

	public Optional<YmirSourceChunk> read(final YmirWorldSource source, final int chunkX, final int chunkZ, final boolean sky) {
		if (!source.contains(chunkX, chunkZ)) {
			return Optional.empty();
		}

		final int sourceX = source.getSourceChunkX(chunkX, chunkZ);
		final int sourceZ = source.getSourceChunkZ(chunkX, chunkZ);
		try {
			return YmirRegionCache.inst().read(YmirRegionCache.inst().getFile(source.getDirectory(), sourceX, sourceZ), sourceX, sourceZ, false).map(root -> this.decorate(this.convert(root.getCompoundTag("Level"), source, sky), source, chunkX, chunkZ));
		} catch (final IOException e) {
			System.err.println("[Ymir] Unable to read the source chunk " + sourceX + ", " + sourceZ + " of " + source.getDirectory() + ": " + e.getMessage());
			return Optional.empty();
		}
	}

	public CompletableFuture<Optional<YmirSourceChunk>> readAsync(final YmirWorldSource source, final int chunkX, final int chunkZ, final boolean sky) {
		return CompletableFuture.supplyAsync(() -> this.read(source, chunkX, chunkZ, sky), this.executor);
	}

	private YmirSourceChunk decorate(final YmirSourceChunk chunk, final YmirWorldSource source, final int chunkX, final int chunkZ) {
		if (source.getDecorator() != null) {
			try {
				source.getDecorator().decorate(chunkX, chunkZ, chunk.getStorages());
			} catch (final RuntimeException e) {
				System.err.println("[Ymir] The decorator of " + source.getDirectory() + " failed on the chunk " + chunkX + ", " + chunkZ + ": " + e);
			}
		}
		return chunk;
	}

	private YmirSourceChunk convert(final NBTTagCompound level, final YmirWorldSource source, final boolean sky) {
		final YmirWorldRotation rotation = source.getRotation();
		final int[] sources = rotation == YmirWorldRotation.NONE ? null : this.sources[rotation.getQuarters()];
		final int[] ids = YmirBlockIdRegistry.inst().getBlocks(source.getDirectory()).orElse(null);
		final int[] flags = this.getBlockFlags();
		final ExtendedBlockStorage[] storages = new ExtendedBlockStorage[16];
		final NBTTagList sections = level.getTagList("Sections", 10);
		for (int index = 0; index < sections.tagCount(); index++) {
			final NBTTagCompound section = sections.getCompoundTagAt(index);
			final int y = section.getByte("Y");
			storages[y] = this.convert(section, y, sky, ids, flags, rotation, sources);
		}

		final NBTTagList entities = level.getTagList("Entities", 10);
		for (int index = 0; index < entities.tagCount(); index++) {
			this.transformEntity(entities.getCompoundTagAt(index), source);
		}

		final NBTTagList tileEntities = level.getTagList("TileEntities", 10);
		for (int index = 0; index < tileEntities.tagCount(); index++) {
			this.transformTileEntity(tileEntities.getCompoundTagAt(index), source);
		}

		final byte[] biomes = level.hasKey("Biomes", 7) ? this.permute(level.getByteArray("Biomes"), sources) : null;
		return YmirSourceChunk.of(storages, biomes, entities, tileEntities);
	}

	private ExtendedBlockStorage convert(final NBTTagCompound section, final int y, final boolean sky, final int[] ids, final int[] flags, final YmirWorldRotation rotation, final int[] sources) {
		if (ids != null) {
			YmirBlockIdRegistry.inst().convert(section, ids);
		}

		final ExtendedBlockStorage storage = new ExtendedBlockStorage(y << 4, sky);
		final byte[] blocks = section.getByteArray("Blocks");
		final byte[] add = section.hasKey("Add", 7) ? section.getByteArray("Add") : null;
		final byte[] data = section.getByteArray("Data");
		final byte[] rotatedBlocks = sources == null ? blocks : new byte[blocks.length];
		final byte[] rotatedData = sources == null ? data : new byte[data.length];
		final byte[] rotatedAdd = sources == null || add == null ? add : new byte[add.length];
		int blockRefs = 0;
		int tickRefs = 0;
		for (int index = 0; index < 4096; index += 2) {
			final int first = sources == null ? index : sources[index];
			final int second = sources == null ? index + 1 : sources[index + 1];
			final int firstId = blocks[first] & 255 | (add == null ? 0 : this.get(add, first) << 8);
			final int secondId = blocks[second] & 255 | (add == null ? 0 : this.get(add, second) << 8);
			blockRefs += (flags[firstId] & 1) + (flags[secondId] & 1);
			tickRefs += (flags[firstId] >> 1) + (flags[secondId] >> 1);
			if (sources != null) {
				rotatedBlocks[index] = blocks[first];
				rotatedBlocks[index + 1] = blocks[second];
				rotatedData[index >> 1] = (byte) (YmirBlockRotationRegistry.inst().rotate(firstId, this.get(data, first), rotation) | YmirBlockRotationRegistry.inst().rotate(secondId, this.get(data, second), rotation) << 4);
				if (add != null) {
					rotatedAdd[index >> 1] = (byte) (this.get(add, first) | this.get(add, second) << 4);
				}
			}
		}

		storage.setBlockMetadataArray(new NibbleArray(rotatedData, 4));
		storage.setBlocklightArray(this.permuteNibbles(section.getByteArray("BlockLight"), sources));
		storage.setBlockLSBArray(rotatedBlocks);
		if (add != null) {
			storage.setBlockMSBArray(new NibbleArray(rotatedAdd, 4));
		}

		if (sky && section.hasKey("SkyLight", 7)) {
			storage.setSkylightArray(this.permuteNibbles(section.getByteArray("SkyLight"), sources));
		}

		try {
			this.blockRefCount.setInt(storage, blockRefs);
			this.tickRefCount.setInt(storage, tickRefs);
		} catch (final IllegalAccessException e) {
			storage.removeInvalidBlocks();
		}
		return storage;
	}

	private synchronized int[] getBlockFlags() {
		if (this.blockFlags == null) {
			final int[] flags = new int[4096];
			for (int id = 0; id < flags.length; id++) {
				final Block block = Block.getBlockById(id);
				flags[id] = block == Blocks.air ? 0 : block.getTickRandomly() ? 3 : 1;
			}
			this.blockFlags = flags;
		}
		return this.blockFlags;
	}

	private byte[] permute(final byte[] values, final int[] sources) {
		if (sources == null) {
			return values;
		}

		final byte[] permuted = new byte[values.length];
		for (int index = 0; index < values.length; index++) {
			permuted[index] = values[sources[index]];
		}
		return permuted;
	}

	private NibbleArray permuteNibbles(final byte[] values, final int[] sources) {
		if (sources == null || this.isUniform(values)) {
			return new NibbleArray(values, 4);
		}

		final byte[] permuted = new byte[values.length];
		for (int index = 0; index < 4096; index += 2) {
			permuted[index >> 1] = (byte) (this.get(values, sources[index]) | this.get(values, sources[index + 1]) << 4);
		}
		return new NibbleArray(permuted, 4);
	}

	private boolean isUniform(final byte[] nibbles) {
		final byte first = nibbles.length == 2048 ? nibbles[0] : 0;
		if (nibbles.length != 2048 || (first & 15) != (first >> 4 & 15)) {
			return false;
		}

		for (int index = 1; index < nibbles.length; index++) {
			if (nibbles[index] != first) {
				return false;
			}
		}
		return true;
	}

	private int get(final byte[] nibbles, final int index) {
		return nibbles[index >> 1] >> ((index & 1) << 2) & 15;
	}

	private void transformEntity(final NBTTagCompound tag, final YmirWorldSource source) {
		final YmirWorldRotation rotation = source.getRotation();
		final NBTTagList position = tag.getTagList("Pos", 6);
		if (position.tagCount() == 3) {
			final double x = position.func_150309_d(0);
			final double z = position.func_150309_d(2);
			final NBTTagList rotated = new NBTTagList();
			rotated.appendTag(new NBTTagDouble(source.getWorldX(x, z)));
			rotated.appendTag(new NBTTagDouble(position.func_150309_d(1)));
			rotated.appendTag(new NBTTagDouble(source.getWorldZ(x, z)));
			tag.setTag("Pos", rotated);
		}

		final NBTTagList look = tag.getTagList("Rotation", 5);
		if (look.tagCount() == 2) {
			final NBTTagList rotated = new NBTTagList();
			rotated.appendTag(new NBTTagFloat(rotation.rotateYaw(look.func_150308_e(0))));
			rotated.appendTag(new NBTTagFloat(look.func_150308_e(1)));
			tag.setTag("Rotation", rotated);
		}

		if (tag.hasKey("TileX", 3) && tag.hasKey("TileZ", 3)) {
			final int x = tag.getInteger("TileX");
			final int z = tag.getInteger("TileZ");
			tag.setInteger("TileX", source.getWorldX(x, z));
			tag.setInteger("TileZ", source.getWorldZ(x, z));
		}

		if (tag.hasKey("Direction", 1)) {
			tag.setByte("Direction", (byte) (tag.getByte("Direction") + rotation.getQuarters() & 3));
			tag.removeTag("Dir");
		}

		if (tag.hasKey("Riding", 10)) {
			this.transformEntity(tag.getCompoundTag("Riding"), source);
		}
	}

	private void transformTileEntity(final NBTTagCompound tag, final YmirWorldSource source) {
		final int x = tag.getInteger("x");
		final int z = tag.getInteger("z");
		tag.setInteger("x", source.getWorldX(x, z));
		tag.setInteger("z", source.getWorldZ(x, z));
		if (tag.hasKey("Rot", 1)) {
			tag.setByte("Rot", (byte) (tag.getByte("Rot") + source.getRotation().getQuarters() * 4 & 15));
		}
	}

}
package fr.paladium.ymir.internal.world.source;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import fr.paladium.ymir.lib.YmirStructureSpawn;
import fr.paladium.ymir.lib.YmirStructureSpawnRegistry;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import net.minecraft.block.Block;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.ChunkCoordIntPair;

public final class YmirSourceStructureMap {

	private final List<Start> starts;
	private final long[]      keys;
	private final Start[][]   values;
	private final int         shift;

	private YmirSourceStructureMap(final List<Start> starts) {
		final Map<Long, List<Start>> chunks = new HashMap<>();
		for (final Start start : starts) {
			for (int chunkX = start.box[0] >> 4; chunkX <= start.box[3] >> 4; chunkX++) {
				for (int chunkZ = start.box[2] >> 4; chunkZ <= start.box[5] >> 4; chunkZ++) {
					chunks.computeIfAbsent(ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ), key -> new ArrayList<>(1)).add(start);
				}
			}
		}

		int bits = 1;
		while (1 << bits < chunks.size() * 2) {
			bits++;
		}

		this.starts = starts;
		this.shift = 64 - bits;
		this.keys = new long[1 << bits];
		this.values = new Start[1 << bits][];
		for (final Map.Entry<Long, List<Start>> entry : chunks.entrySet()) {
			int slot = this.slot(entry.getKey());
			while (this.values[slot] != null) {
				slot = slot + 1 & this.keys.length - 1;
			}
			this.keys[slot] = entry.getKey();
			this.values[slot] = entry.getValue().toArray(new Start[0]);
		}
	}

	public static YmirSourceStructureMap load(final File directory) {
		final List<Start> starts = new ArrayList<>();
		final File[] files = new File(directory, "data").listFiles((parent, name) -> name.endsWith(".dat"));
		if (files != null) {
			for (final File file : files) {
				try (final FileInputStream input = new FileInputStream(file)) {
					final NBTTagCompound features = CompressedStreamTools.readCompressed(input).getCompoundTag("data").getCompoundTag("Features");
					final String name = file.getName().substring(0, file.getName().length() - 4);
					for (final Object key : features.func_150296_c()) {
						final NBTTagCompound tag = features.getCompoundTag((String) key);
						final int[] box = tag.getIntArray("BB");
						final NBTTagList children = tag.getTagList("Children", 10);
						if (box.length != 6 || children.tagCount() == 0 || tag.hasKey("Valid") && !tag.getBoolean("Valid")) {
							continue;
						}

						final int[] pieces = new int[children.tagCount() * 6];
						for (int index = 0; index < children.tagCount(); index++) {
							final int[] piece = children.getCompoundTagAt(index).getIntArray("BB");
							if (piece.length == 6) {
								System.arraycopy(piece, 0, pieces, index * 6, 6);
							}
						}
						starts.add(new Start(name, children.getCompoundTagAt(0).getString("id"), box, pieces));
					}
				} catch (final IOException e) {
					System.err.println("[Ymir] Unable to read the structures of " + file + ": " + e.getMessage());
				}
			}
		}
		return new YmirSourceStructureMap(starts);
	}

	public Optional<List<?>> getCreatures(final EnumCreatureType type, final int x, final int y, final int z, final Predicate<Block> below) {
		final Start[] starts = this.get(ChunkCoordIntPair.chunkXZ2Int(x >> 4, z >> 4));
		if (starts == null) {
			return Optional.empty();
		}

		for (final Start start : starts) {
			if (start.contains(x, z) && start.containsPiece(x, y, z)) {
				final Optional<YmirStructureSpawn> spawn = YmirStructureSpawnRegistry.inst().get(start.name);
				if (spawn.isPresent() && spawn.get().matches(type, start.first)) {
					return Optional.of(spawn.get().getCreatures());
				}
			}
		}

		for (final Start start : starts) {
			if (start.contains(x, z)) {
				final Optional<YmirStructureSpawn> spawn = YmirStructureSpawnRegistry.inst().get(start.name);
				if (spawn.isPresent() && spawn.get().getGround() != null && spawn.get().matches(type, start.first) && below.test(spawn.get().getGround())) {
					return Optional.of(spawn.get().getCreatures());
				}
			}
		}
		return Optional.empty();
	}

	public Optional<int[]> findNearest(final String name, final int x, final int y, final int z, final BiPredicate<Integer, Integer> accept) {
		int[] nearest = null;
		long distance = Long.MAX_VALUE;
		for (final Start start : this.starts) {
			if (!start.name.equals(name)) {
				continue;
			}

			final int[] center = start.getCenter();
			final long dx = center[0] - x;
			final long dy = center[1] - y;
			final long dz = center[2] - z;
			final long current = dx * dx + dy * dy + dz * dz;
			if (current < distance && accept.test(center[0], center[2])) {
				distance = current;
				nearest = center;
			}
		}
		return Optional.ofNullable(nearest);
	}

	private Start[] get(final long key) {
		if (this.starts.isEmpty()) {
			return null;
		}

		int slot = this.slot(key);
		while (this.values[slot] != null) {
			if (this.keys[slot] == key) {
				return this.values[slot];
			}
			slot = slot + 1 & this.keys.length - 1;
		}
		return null;
	}

	private int slot(final long key) {
		return (int) (key * 0x9E3779B97F4A7C15L >>> this.shift);
	}

	@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
	private static final class Start {

		private final String name;
		private final String first;
		private final int[]  box;
		private final int[]  pieces;

		private boolean contains(final int x, final int z) {
			return x >= this.box[0] && x <= this.box[3] && z >= this.box[2] && z <= this.box[5];
		}

		private boolean containsPiece(final int x, final int y, final int z) {
			for (int index = 0; index < this.pieces.length; index += 6) {
				if (x >= this.pieces[index] && y >= this.pieces[index + 1] && z >= this.pieces[index + 2] && x <= this.pieces[index + 3] && y <= this.pieces[index + 4] && z <= this.pieces[index + 5]) {
					return true;
				}
			}
			return false;
		}

		private int[] getCenter() {
			return new int[] { this.pieces[0] + (this.pieces[3] - this.pieces[0] + 1) / 2, this.pieces[1] + (this.pieces[4] - this.pieces[1] + 1) / 2, this.pieces[2] + (this.pieces[5] - this.pieces[2] + 1) / 2 };
		}

	}

}
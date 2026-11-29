package fr.paladium.ymir.lib;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.bukkit.World;

import fr.paladium.ymir.internal.world.YmirWorldChunks;
import fr.paladium.ymir.internal.world.YmirWorldDimensions;
import fr.paladium.ymir.internal.world.YmirWorldFiles;
import fr.paladium.ymir.internal.world.YmirWorldSaves;
import fr.paladium.ymir.internal.world.YmirWorldZones;
import fr.paladium.ymir.internal.world.backend.YmirWorldBackend;
import fr.paladium.ymir.internal.world.source.YmirSourceStructures;
import fr.paladium.ymir.lib.event.YmirWorldEvent;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;

@Getter
public final class YmirWorld {

	private final YmirWorldConfig    config;
	private final List<YmirWorldBox> bounds = new ArrayList<>();

	private long        emptySince;
	private WorldServer handle;

	@Getter(AccessLevel.NONE) private boolean reset;
	@Getter(AccessLevel.NONE) private boolean fresh;
	@Getter(AccessLevel.NONE) private boolean deleted;
	@Getter(AccessLevel.NONE) private boolean prepared;

	protected YmirWorld(final @NonNull YmirWorldConfig config) {
		this.config = config;
	}

	public boolean isLoaded() {
		if (this.handle == null) {
			return false;
		}

		final int dimensionId = this.handle.provider.dimensionId;
		if (DimensionManager.getWorld(dimensionId) == this.handle) {
			return true;
		}

		this.handle = null;
		Ymir.detach(dimensionId, this);
		YmirWorldDimensions.unregister(dimensionId);
		return false;
	}

	public @NonNull String getName() {
		return this.config.getName();
	}

	public @NonNull File getDirectory() {
		return YmirWorldFiles.getDirectory(this.getName());
	}

	public int getDimensionId() {
		return this.require().handle.provider.dimensionId;
	}

	public World getBukkitWorld() {
		return this.isLoaded() ? YmirWorldBackend.get().getBukkitWorld(this) : null;
	}

	public @NonNull YmirWorld keepAlive() {
		this.emptySince = System.currentTimeMillis();
		return this;
	}

	public @NonNull List<EntityPlayerMP> getPlayers() {
		final List<EntityPlayerMP> players = new ArrayList<>();
		if (!this.isLoaded()) {
			return players;
		}

		final int dimensionId = this.getDimensionId();
		for (final Object entity : MinecraftServer.getServer().getConfigurationManager().playerEntityList) {
			if (entity instanceof EntityPlayerMP && ((EntityPlayerMP) entity).dimension == dimensionId) {
				players.add((EntityPlayerMP) entity);
			}
		}

		return players;
	}

	public @NonNull YmirWorld save() {
		if (this.isLoaded()) {
			YmirWorldBackend.get().save(this);
		}
		return this;
	}

	public @NonNull YmirWorld load() {
		if (this.deleted) {
			throw new YmirWorldException("The world " + this.getName() + " has been deleted");
		}

		if (this.isLoaded()) {
			return this;
		}

		if (this.getName().equals(YmirWorldFiles.getMainWorldName())) {
			throw new YmirWorldException("The main world " + this.getName() + " cannot be managed by Ymir");
		}

		this.prepare();
		if (!this.reset) {
			YmirWorldFiles.reset(this.getDirectory(), this.config);
		}
		this.reset = false;

		this.handle = YmirWorldBackend.get().load(this);
		if (YmirWorldSaves.isBatched(this)) {
			this.handle.levelSaving = true;
		}
		this.config.getGamerules().forEach(this::setGamerule);
		this.climate();
		this.keepAlive();
		Ymir.attach(this);

		if (this.fresh) {
			this.fresh = false;
			this.platform();
			MinecraftForge.EVENT_BUS.post(new YmirWorldEvent.Create(this));
		}

		MinecraftForge.EVENT_BUS.post(new YmirWorldEvent.Load(this));
		return this;
	}

	public boolean unload() {
		return this.unload(true);
	}

	public boolean unload(final boolean save) {
		return this.unload(save, true);
	}

	private boolean unload(final boolean save, final boolean release) {
		if (!this.isLoaded()) {
			return true;
		}

		if (!this.getPlayers().isEmpty()) {
			return false;
		}

		final int dimensionId = this.getDimensionId();
		final boolean saving = save && !this.config.isTemporary();
		final boolean written = saving || !this.handle.levelSaving || YmirWorldSaves.isBatched(this);
		if (saving && YmirWorldSaves.isBatched(this)) {
			this.handle.levelSaving = false;
		}

		if (!YmirWorldBackend.get().unload(this, saving)) {
			return false;
		}

		MinecraftForge.EVENT_BUS.post(new YmirWorldEvent.Unload(this));
		this.handle = null;
		Ymir.detach(dimensionId, this);

		if (release) {
			YmirWorldFiles.release(this.getDirectory(), written);
		}
		YmirWorldDimensions.unregister(dimensionId);
		return true;
	}

	public void delete() {
		if (!this.unload(false, false)) {
			throw new YmirWorldException("The world " + this.getName() + " still contains players");
		}

		this.deleted = true;
		MinecraftForge.EVENT_BUS.post(new YmirWorldEvent.Delete(this));
		Ymir.forget(this);

		YmirWorldFiles.discard(this.config);
	}

	public @NonNull CompletableFuture<YmirWorld> copy(final @NonNull String name) {
		return Ymir.copy(this.config, this.config.copy(name));
	}

	public @NonNull CompletableFuture<YmirWorld> copy(final @NonNull YmirWorldConfig config) {
		return Ymir.copy(this.config, config);
	}

	public boolean teleport(final @NonNull EntityPlayerMP player) {
		final ChunkCoordinates spawn = this.load().handle.getSpawnPoint();
		return this.teleport(player, spawn.posX + 0.5D, spawn.posY, spawn.posZ + 0.5D, YmirWorldBackend.get().getSpawnYaw(this), YmirWorldBackend.get().getSpawnPitch(this));
	}

	public boolean teleport(final @NonNull EntityPlayerMP player, final double x, final double y, final double z, final float yaw, final float pitch) {
		if (!this.contains(MathHelper.floor_double(x) >> 4, MathHelper.floor_double(z) >> 4)) {
			System.err.println("[Ymir] Refused to teleport " + player.getCommandSenderName() + " outside the zone of the world " + this.getName() + " (" + x + ", " + y + ", " + z + ")");
			return false;
		}

		final boolean teleported = YmirWorldBackend.get().teleport(this.load(), player, x, y, z, yaw, pitch);
		if (teleported && player.worldObj == this.handle) {
			this.relocate(player);
		}
		return teleported;
	}

	public @NonNull CompletableFuture<YmirWorld> preload(final @NonNull ChunkCoordIntPair... chunks) {
		return this.preload(Arrays.asList(chunks));
	}

	public @NonNull CompletableFuture<YmirWorld> preload(final int chunkX, final int chunkZ, final int radius) {
		final List<ChunkCoordIntPair> chunks = new ArrayList<>();
		for (int x = chunkX - radius; x <= chunkX + radius; x++) {
			for (int z = chunkZ - radius; z <= chunkZ + radius; z++) {
				chunks.add(new ChunkCoordIntPair(x, z));
			}
		}
		return this.preload(chunks);
	}

	public @NonNull CompletableFuture<YmirWorld> preload(final @NonNull Collection<ChunkCoordIntPair> chunks) {
		return YmirWorldChunks.preload(this.require(), chunks);
	}

	public @NonNull YmirWorld addBounds(final @NonNull YmirWorldBox box) {
		this.bounds.add(box);
		if (this.isLoaded()) {
			YmirWorldZones.add(this.handle, box);
		}
		return this;
	}

	public @NonNull YmirWorld removeBounds(final @NonNull YmirWorldBox box) {
		if (this.bounds.remove(box) && this.isLoaded()) {
			YmirWorldZones.remove(this.handle, box);
		}
		return this;
	}

	public boolean contains(final int chunkX, final int chunkZ) {
		return this.bounds.isEmpty() || this.bounds.stream().anyMatch(box -> box.contains(chunkX, chunkZ));
	}

	public @NonNull List<YmirWorldBox> getBounds() {
		return Collections.unmodifiableList(this.bounds);
	}

	public @NonNull YmirWorld setSpawn(final int x, final int y, final int z) {
		YmirWorldBackend.get().setSpawn(this.require(), x, y, z);
		return this;
	}

	public @NonNull YmirWorld setSpawn(final int x, final int y, final int z, final float yaw, final float pitch) {
		YmirWorldBackend.get().setSpawn(this.require(), x, y, z, yaw, pitch);
		return this;
	}

	public @NonNull YmirWorld setGamerule(final @NonNull String key, final boolean value) {
		return this.setGamerule(key, String.valueOf(value));
	}

	public @NonNull YmirWorld setGamerule(final @NonNull String key, final @NonNull String value) {
		this.require().handle.getGameRules().setOrCreateGameRule(key, value);
		return this;
	}

	@NonNull YmirWorld prepare() {
		if (!this.prepared) {
			YmirWorldFiles.await(this.getName());
			this.fresh = !Ymir.exists(this.getName());
			YmirWorldFiles.prepare(this.config);
			this.bounds.addAll(YmirWorldZones.resolve(this.config));
			if (this.config.getSource() != null) {
				YmirSourceStructures.inst().get(this.config.getSource().getDirectory());
			}
			YmirWorldFiles.reset(this.getDirectory(), this.config);
			this.reset = true;
			this.prepared = true;
		}
		return this;
	}

	@NonNull CompletableFuture<YmirWorld> preloadSpawn() {
		if (this.config.getPreload() <= 0) {
			return CompletableFuture.completedFuture(this);
		}

		final ChunkCoordinates spawn = this.require().handle.getSpawnPoint();
		return this.preload(spawn.posX >> 4, spawn.posZ >> 4, this.config.getPreload());
	}

	private @NonNull YmirWorld require() {
		if (!this.isLoaded()) {
			throw new YmirWorldException("The world " + this.getName() + " is not loaded");
		}
		return this;
	}

	private void relocate(final EntityPlayerMP player) {
		final int chunkX = MathHelper.floor_double(player.posX / 16D);
		final int chunkZ = MathHelper.floor_double(player.posZ / 16D);
		if (player.addedToChunk && player.chunkCoordX == chunkX && player.chunkCoordZ == chunkZ) {
			return;
		}

		if (player.addedToChunk && this.handle.getChunkProvider().chunkExists(player.chunkCoordX, player.chunkCoordZ)) {
			this.handle.getChunkFromChunkCoords(player.chunkCoordX, player.chunkCoordZ).removeEntityAtIndex(player, player.chunkCoordY);
		}
		this.handle.getChunkFromChunkCoords(chunkX, chunkZ).addEntity(player);
	}

	private void climate() {
		if (this.config.getTime() != null) {
			this.handle.setWorldTime(this.config.getTime());
			this.setGamerule("doDaylightCycle", false);
		}

		if (!this.config.isWeather()) {
			final WorldInfo info = this.handle.getWorldInfo();
			info.setRaining(false);
			info.setThundering(false);
			info.setRainTime(Integer.MAX_VALUE);
			info.setThunderTime(Integer.MAX_VALUE);
		}
	}

	private void platform() {
		if (this.config.getPlatform() <= 0) {
			return;
		}

		final ChunkCoordinates spawn = this.handle.getSpawnPoint();
		for (int x = -this.config.getPlatform(); x <= this.config.getPlatform(); x++) {
			for (int z = -this.config.getPlatform(); z <= this.config.getPlatform(); z++) {
				this.handle.setBlock(spawn.posX + x, spawn.posY - 1, spawn.posZ + z, this.config.getPlatformBlock());
			}
		}
	}

}
package fr.paladium.ymir.lib;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import lombok.NonNull;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Blocks;
import net.minecraft.world.gen.structure.MapGenNetherBridge;
import net.minecraft.world.gen.structure.MapGenScatteredFeature;

public final class YmirStructureSpawnRegistry {

	private static final YmirStructureSpawnRegistry INSTANCE = new YmirStructureSpawnRegistry();

	private final Map<String, YmirStructureSpawn> spawns = new ConcurrentHashMap<>();

	private YmirStructureSpawnRegistry() {
		this.register("Fortress", YmirStructureSpawn.create(EnumCreatureType.monster, new MapGenNetherBridge().getSpawnList()).ground(Blocks.nether_brick));
		this.register("Temple", YmirStructureSpawn.create(EnumCreatureType.monster, new MapGenScatteredFeature().getScatteredFeatureSpawnList()).pieces("TeSH"));
	}

	public static @NonNull YmirStructureSpawnRegistry inst() {
		return YmirStructureSpawnRegistry.INSTANCE;
	}

	public @NonNull YmirStructureSpawnRegistry register(final @NonNull String structure, final @NonNull YmirStructureSpawn spawn) {
		this.spawns.put(structure, spawn);
		return this;
	}

	public @NonNull Optional<YmirStructureSpawn> get(final @NonNull String structure) {
		return Optional.ofNullable(this.spawns.get(structure));
	}

}
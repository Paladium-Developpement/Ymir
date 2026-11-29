package fr.paladium.ymir.internal.world.source;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class YmirSourceStructures {

	private static final YmirSourceStructures INSTANCE = new YmirSourceStructures();

	private final Map<File, YmirSourceStructureMap> structures = new ConcurrentHashMap<>();

	public static YmirSourceStructures inst() {
		return YmirSourceStructures.INSTANCE;
	}

	public YmirSourceStructureMap get(final File directory) {
		return this.structures.computeIfAbsent(directory.getAbsoluteFile(), YmirSourceStructureMap::load);
	}

}
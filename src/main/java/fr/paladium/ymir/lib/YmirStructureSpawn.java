package fr.paladium.ymir.lib;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import net.minecraft.block.Block;
import net.minecraft.entity.EnumCreatureType;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class YmirStructureSpawn {

	private final EnumCreatureType type;
	private final List<?>          creatures;

	@Getter(AccessLevel.NONE)
	private final Set<String> pieces = new HashSet<>();

	private Block ground;

	public static @NonNull YmirStructureSpawn create(final @NonNull EnumCreatureType type, final @NonNull List<?> creatures) {
		return new YmirStructureSpawn(type, creatures);
	}

	public @NonNull YmirStructureSpawn pieces(final @NonNull String... pieces) {
		this.pieces.addAll(Arrays.asList(pieces));
		return this;
	}

	public @NonNull YmirStructureSpawn ground(final @NonNull Block ground) {
		this.ground = ground;
		return this;
	}

	public boolean matches(final @NonNull EnumCreatureType type, final @NonNull String piece) {
		return this.type == type && (this.pieces.isEmpty() || this.pieces.contains(piece));
	}

	public @NonNull Set<String> getPieces() {
		return Collections.unmodifiableSet(this.pieces);
	}

}
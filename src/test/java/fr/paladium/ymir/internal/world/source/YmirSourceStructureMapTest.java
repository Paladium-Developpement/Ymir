package fr.paladium.ymir.internal.world.source;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import fr.paladium.ymir.lib.YmirWorldRotation;
import fr.paladium.ymir.lib.YmirWorldSource;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.RegistrySimple;

public class YmirSourceStructureMapTest {

	private static final int[] START = { -40, 40, -40, 30, 80, 20 };
	private static final int[] BRIDGE = { -40, 48, -10, 30, 58, -4 };
	private static final int[] TOWER = { 10, 40, -40, 20, 80, 20 };

	@BeforeClass
	public static void registerBlocks() throws ReflectiveOperationException {
		final Field objects = RegistrySimple.class.getDeclaredField("registryObjects");
		objects.setAccessible(true);
		final Map<Object, Object> registry = (Map<Object, Object>) objects.get(Block.blockRegistry);
		registry.put("minecraft:nether_brick", new Block(Material.rock) {});
		registry.put("minecraft:netherrack", new Block(Material.rock) {});
	}

	@Test
	public void piecesGiveTheSpawnListOfTheirStructure() throws IOException {
		final YmirSourceStructureMap map = YmirSourceStructureMap.load(this.createSource("Fortress", "NeBS"));
		final Optional<List<?>> bridge = map.getCreatures(EnumCreatureType.monster, -20, 50, -6, block -> false);
		Assert.assertTrue(bridge.isPresent());
		Assert.assertEquals(4, bridge.get().size());
		Assert.assertTrue(map.getCreatures(EnumCreatureType.monster, 15, 79, 0, block -> false).isPresent());
		Assert.assertFalse(map.getCreatures(EnumCreatureType.monster, -20, 59, -6, block -> false).isPresent());
		Assert.assertFalse(map.getCreatures(EnumCreatureType.creature, -20, 50, -6, block -> false).isPresent());
		Assert.assertFalse(map.getCreatures(EnumCreatureType.monster, 31, 50, -6, block -> true).isPresent());
	}

	@Test
	public void netherBricksExtendTheFortressToItsWholeBox() throws IOException {
		final YmirSourceStructureMap map = YmirSourceStructureMap.load(this.createSource("Fortress", "NeBS"));
		Assert.assertTrue(map.getCreatures(EnumCreatureType.monster, -30, 70, 10, block -> block == Blocks.nether_brick).isPresent());
		Assert.assertFalse(map.getCreatures(EnumCreatureType.monster, -30, 70, 10, block -> block == Blocks.netherrack).isPresent());
	}

	@Test
	public void templesOnlySpawnInSwampHuts() throws IOException {
		Assert.assertTrue(YmirSourceStructureMap.load(this.createSource("Temple", "TeSH")).getCreatures(EnumCreatureType.monster, -20, 50, -6, block -> true).isPresent());
		Assert.assertFalse(YmirSourceStructureMap.load(this.createSource("Temple", "TeDP")).getCreatures(EnumCreatureType.monster, -20, 50, -6, block -> true).isPresent());
	}

	@Test
	public void unknownStructuresAndEmptySourcesSpawnNothing() throws IOException {
		Assert.assertFalse(YmirSourceStructureMap.load(this.createSource("Mineshaft", "MSRoom")).getCreatures(EnumCreatureType.monster, -20, 50, -6, block -> true).isPresent());
		Assert.assertFalse(YmirSourceStructureMap.load(Files.createTempDirectory("ymir-empty").toFile()).getCreatures(EnumCreatureType.monster, 0, 64, 0, block -> true).isPresent());
	}

	@Test
	public void rotatedWorldsFindThePiecesWhereTheirBlocksAre() throws IOException {
		final YmirSourceStructureMap map = YmirSourceStructureMap.load(this.createSource("Fortress", "NeBS"));
		final Random random = new Random(42L);
		for (final YmirWorldRotation rotation : YmirWorldRotation.values()) {
			final YmirWorldSource source = YmirWorldSource.create(new File(".")).offset(random.nextInt(200) - 100, random.nextInt(200) - 100).rotation(rotation);
			for (int sample = 0; sample < 2000; sample++) {
				final int sourceX = -60 + random.nextInt(110);
				final int sourceZ = -60 + random.nextInt(100);
				final int y = 40 + random.nextInt(45);
				final int x = source.getWorldX(sourceX, sourceZ);
				final int z = source.getWorldZ(sourceX, sourceZ);
				Assert.assertEquals(sourceX, source.getSourceX(x, z));
				Assert.assertEquals(sourceZ, source.getSourceZ(x, z));
				final boolean expected = this.contains(YmirSourceStructureMapTest.BRIDGE, sourceX, y, sourceZ) || this.contains(YmirSourceStructureMapTest.TOWER, sourceX, y, sourceZ);
				Assert.assertEquals(expected, map.getCreatures(EnumCreatureType.monster, source.getSourceX(x, z), y, source.getSourceZ(x, z), block -> false).isPresent());
			}
		}
	}

	@Test
	public void nearestStructureIsTheCenterOfItsFirstPiece() throws IOException {
		final YmirSourceStructureMap map = YmirSourceStructureMap.load(this.createSource("Fortress", "NeBS"));
		Assert.assertArrayEquals(new int[] { -5, 53, -7 }, map.findNearest("Fortress", 500, 64, 500, (x, z) -> true).orElse(null));
		Assert.assertFalse(map.findNearest("Fortress", 0, 64, 0, (x, z) -> false).isPresent());
		Assert.assertFalse(map.findNearest("Stronghold", 0, 64, 0, (x, z) -> true).isPresent());
	}

	private boolean contains(final int[] box, final int x, final int y, final int z) {
		return x >= box[0] && y >= box[1] && z >= box[2] && x <= box[3] && y <= box[4] && z <= box[5];
	}

	private File createSource(final String name, final String first) throws IOException {
		final File directory = Files.createTempDirectory("ymir-structures").toFile();
		final File data = new File(directory, "data");
		Assert.assertTrue(data.mkdirs());

		final NBTTagList children = new NBTTagList();
		children.appendTag(this.piece(first, YmirSourceStructureMapTest.BRIDGE));
		children.appendTag(this.piece("NeCTB", YmirSourceStructureMapTest.TOWER));
		final NBTTagCompound start = new NBTTagCompound();
		start.setString("id", name);
		start.setInteger("ChunkX", -3);
		start.setInteger("ChunkZ", -3);
		start.setTag("BB", new NBTTagIntArray(YmirSourceStructureMapTest.START));
		start.setTag("Children", children);
		final NBTTagCompound features = new NBTTagCompound();
		features.setTag("[-3,-3]", start);
		final NBTTagCompound content = new NBTTagCompound();
		content.setTag("Features", features);
		final NBTTagCompound root = new NBTTagCompound();
		root.setTag("data", content);
		try (final FileOutputStream output = new FileOutputStream(new File(data, name + ".dat"))) {
			CompressedStreamTools.writeCompressed(root, output);
		}
		return directory;
	}

	private NBTTagCompound piece(final String id, final int[] box) {
		final NBTTagCompound piece = new NBTTagCompound();
		piece.setString("id", id);
		piece.setTag("BB", new NBTTagIntArray(box));
		return piece;
	}

}
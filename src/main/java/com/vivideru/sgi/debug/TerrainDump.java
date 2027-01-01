package com.vivideru.sgi.debug;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.vivideru.sgi.StructureGenerationImprover;
import com.vivideru.sgi.config.StructureConfigManager;
import com.vivideru.sgi.worldgen.NaturalHeights;
import com.vivideru.sgi.worldgen.StructureFilter;
import com.vivideru.sgi.worldgen.Timing;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid = "structure_generation_improver")
public final class TerrainDump {
    private static final int DEFAULT_RADIUS = 128;
    private static final int MAX_RADIUS = 256;

    private TerrainDump() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("sgi")
                        .requires(s -> s.hasPermission(2))
                        .then(Commands.literal("dump")
                                .executes(c -> dump(c.getSource(), DEFAULT_RADIUS))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(16, MAX_RADIUS))
                                        .executes(c -> dump(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
                        .then(Commands.literal("timing")
                                .executes(c -> {
                                    c.getSource().sendSuccess(() -> Component.literal(Timing.report()), false);
                                    return 1;
                                }))
        );
    }

    private static int dump(CommandSourceStack source, int radius) {
        ServerLevel level = source.getLevel();
        BlockPos centre = BlockPos.containing(source.getPosition());
        int x0 = centre.getX() - radius;
        int z0 = centre.getZ() - radius;
        int size = 2 * radius + 1;
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        RandomState random = level.getChunkSource().randomState();
        StructureManager structures = level.structureManager();
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        StructureConfigManager.Settings settings = StructureConfigManager.settings();
        ArrayList<String> lines = new ArrayList<>(size + 64);
        lines.add("# SGI terrain dump: origin " + x0 + " " + z0 + ", size " + size + ", centre " + centre.getX() + " " + centre.getZ() + ", sea " + generator.getSeaLevel() + ", seed " + level.getSeed());
        LinkedHashMap<String, StructureStart> seen = new LinkedHashMap<>();
        int cx0 = Math.floorDiv(x0, 16);
        int cz0 = Math.floorDiv(z0, 16);
        int cx1 = Math.floorDiv(x0 + size - 1, 16);
        int cz1 = Math.floorDiv(z0 + size - 1, 16);
        for (int cz = cz0; cz <= cz1; ++cz) {
            for (int cx = cx0; cx <= cx1; ++cx) {
                for (StructureStart start : structures.startsForStructure(new ChunkPos(cx, cz), s -> true)) {
                    if (start == null || !start.isValid()) continue;
                    ResourceLocation id = registry.getKey(start.getStructure());
                    seen.putIfAbsent(start.getChunkPos().toLong() + ":" + id, start);
                }
            }
        }
        for (StructureStart start : seen.values()) {
            ResourceLocation id = registry.getKey(start.getStructure());
            StructureFilter.Plan plan = StructureFilter.plan(generator, random, level, level.registryAccess(), start, settings);
            BoundingBox bb = start.getBoundingBox();
            lines.add(String.format(Locale.ROOT, "S %s %s %d %d %d %d %d %d %d",
                    id, plan.verdict(), plan.anchorY(), bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ()));
            if (plan.site() != null) {
                lines.add("#   " + StructureFilter.describe(plan));
            }
            for (BoundingBox pb : plan.pieceBoxes()) {
                lines.add(String.format(Locale.ROOT, "P %d %d %d %d %d %d",
                        pb.minX(), pb.minY(), pb.minZ(), pb.maxX(), pb.maxY(), pb.maxZ()));
            }
        }
        HashMap<Long, ChunkAccess> chunks = new HashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        StringBuilder row = new StringBuilder(size * 6);
        for (int dz = 0; dz < size; ++dz) {
            int z = z0 + dz;
            row.setLength(0);
            row.append("A ");
            for (int dx = 0; dx < size; ++dx) {
                int x = x0 + dx;
                ChunkAccess chunk = chunks.computeIfAbsent(ChunkPos.asLong(x >> 4, z >> 4), k -> level.getChunk(x >> 4, z >> 4));
                int h = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x & 0xF, z & 0xF);
                if (dx > 0) row.append(' ');
                row.append(h);
            }
            lines.add(row.toString());
        }
        for (int dz = 0; dz < size; ++dz) {
            int z = z0 + dz;
            row.setLength(0);
            row.append("N ");
            for (int dx = 0; dx < size; ++dx) {
                int x = x0 + dx;
                int h = NaturalHeights.at(generator, random, level, x, z);
                if (dx > 0) row.append(' ');
                row.append(h);
            }
            lines.add(row.toString());
        }
        for (int dz = 0; dz < size; ++dz) {
            int z = z0 + dz;
            row.setLength(0);
            row.append("W ");
            for (int dx = 0; dx < size; ++dx) {
                int x = x0 + dx;
                ChunkAccess chunk = chunks.get(ChunkPos.asLong(x >> 4, z >> 4));
                int h = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 0xF, z & 0xF);
                if (dx > 0) row.append(' ');
                row.append(h);
            }
            lines.add(row.toString());
        }
        for (int dz = 0; dz < size; ++dz) {
            int z = z0 + dz;
            row.setLength(0);
            row.append("B ");
            for (int dx = 0; dx < size; ++dx) {
                int x = x0 + dx;
                ChunkAccess chunk = chunks.get(ChunkPos.asLong(x >> 4, z >> 4));
                int h = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x & 0xF, z & 0xF);
                BlockState state = chunk.getBlockState(pos.set(x, h, z));
                String name = state.getBlock().builtInRegistryHolder().key().location().getPath();
                if (dx > 0) row.append(' ');
                row.append(name);
            }
            lines.add(row.toString());
        }
        Path out = FMLPaths.GAMEDIR.get().resolve("sgi-dump-" + centre.getX() + "-" + centre.getZ() + ".txt");
        try {
            Files.write(out, lines);
        } catch (IOException e) {
            source.sendFailure(Component.literal("Dump failed: " + e.getMessage()));
            return 0;
        }
        StructureGenerationImprover.LOGGER.info("Wrote SGI terrain dump to {}", out);
        source.sendSuccess(() -> Component.literal("Wrote " + out + " (" + seen.size() + " structures, " + size + "x" + size + ")"), false);
        return 1;
    }
}

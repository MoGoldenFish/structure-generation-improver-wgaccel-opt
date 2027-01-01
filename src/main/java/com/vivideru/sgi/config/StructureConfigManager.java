package com.vivideru.sgi.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vivideru.sgi.StructureGenerationImprover;
import com.vivideru.sgi.worldgen.DecorationFilter;
import com.vivideru.sgi.worldgen.NaturalHeights;
import com.vivideru.sgi.worldgen.PieceFloor;
import com.vivideru.sgi.worldgen.StructureFilter;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

@EventBusSubscriber(modid = "structure_generation_improver")
public final class StructureConfigManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FMLPaths.CONFIGDIR.get().resolve("structure_generation_improver.json");
    private static final Path TEMPLATES_PATH = FMLPaths.CONFIGDIR.get().resolve("structure_generation_improver.templates.txt");
    private static final String K_MIN_HEIGHT = "Min structure height";
    private static final String K_MAX_HEIGHT = "Max structure height";
    private static final String K_AUTO_SKIP = "Auto skip floating structures";
    private static final String K_FLOAT_GAP = "Floating air gap";
    private static final String K_FLOAT_RATIO = "Floating column ratio";
    private static final String K_WATER_RATIO = "Water column ratio";
    private static final String K_SKIP_TA_NONE = "Treat terrain adaptation none as floating hint";
    private static final String K_SHAPING = "Terrain shaping";
    private static final String K_BLEND_RADIUS = "Blend radius";
    private static final String K_BLEND_MAX = "Max blend radius";
    private static final String K_BLEND_PER_BLOCK = "Blend radius per block of height";
    private static final String K_FLAT_MARGIN = "Flat margin";
    private static final String K_IRREGULARITY = "Shape irregularity";
    private static final String K_EXTRA_WIDTH = "Shape extra width";
    private static final String K_FTF_FAST_HEIGHT = "FreeTerraForged fast height lookup";
    private static final String K_FAST_OUTER_SLOPE = "Fast outer slope interpolation";
    private static final String K_SHELL = "Shell settings";
    private static final String K_STRUCT_BL = "Structure blacklist";
    private static final String K_FOUND_BL = "Foundation blacklist";
    private static final String K_FORCE = "Force list";
    private static volatile Settings SETTINGS = Settings.defaults();
    private static final JsonObject UNREADABLE = new JsonObject();

    private StructureConfigManager() {
    }

    public static Settings settings() {
        return SETTINGS;
    }

    public static int getMinStructureHeight() {
        return SETTINGS.minHeight();
    }

    public static int getMaxStructureHeight() {
        return SETTINGS.maxHeight();
    }

    public static boolean isStructureBlacklisted(ResourceLocation id) {
        return SETTINGS.structureBlacklist().matchesId(id);
    }

    public static boolean isFoundationBlacklisted(ResourceLocation id) {
        return SETTINGS.foundationBlacklist().matchesId(id);
    }

    public static List<String> getStructureBlacklistRaw() {
        return SETTINGS.structureBlacklist().raw();
    }

    public static Map<ResourceLocation, ShellSettings> getAllShellSettings() {
        return SETTINGS.shells();
    }

    public static boolean hasShell(ResourceLocation id) {
        return SETTINGS.shells().containsKey(id);
    }

    public static ShellSettings getShellSettings(ResourceLocation id) {
        return SETTINGS.shells().get(id);
    }

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        generateOrUpdateConfig(event.getServer());
        loadConfig();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        StructureFilter.clearCache();
        NaturalHeights.clearCache();
        PieceFloor.clearCache();
        DecorationFilter.clearCache();
    }

    private static JsonObject readExisting() {
        if (!Files.exists(CONFIG_PATH)) {
            return null;
        }
        try (BufferedReader reader = Files.newBufferedReader(CONFIG_PATH)) {
            return GSON.fromJson(reader, JsonObject.class);
        } catch (IOException | RuntimeException e) {
            StructureGenerationImprover.LOGGER.warn("Could not read {}: {}", CONFIG_PATH, e.toString());
            return UNREADABLE;
        }
    }

    private static int getInt(JsonObject o, String key, int def) {
        try {
            return o != null && o.has(key) ? o.get(key).getAsInt() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static double getDouble(JsonObject o, String key, double def) {
        try {
            if (o == null || !o.has(key)) {
                return def;
            }
            double v = o.get(key).getAsDouble();
            return Double.isFinite(v) ? v : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static boolean getBool(JsonObject o, String key, boolean def) {
        try {
            return o != null && o.has(key) ? o.get(key).getAsBoolean() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static JsonArray getArray(JsonObject o, String key, JsonArray def) {
        try {
            return o != null && o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static JsonObject getObject(JsonObject o, String key, JsonObject def) {
        try {
            return o != null && o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static JsonArray arrayOf(String... values) {
        JsonArray a = new JsonArray();
        for (String v : values) {
            a.add(v);
        }
        return a;
    }

    private static void generateOrUpdateConfig(MinecraftServer server) {
        Settings d = Settings.defaults();
        JsonObject existing = readExisting();
        if (existing == UNREADABLE) {
            StructureGenerationImprover.LOGGER.warn("{} is not valid JSON: it is left untouched and the defaults are used until it is fixed", CONFIG_PATH);
            writeTemplateList(server);
            return;
        }
        boolean fresh = existing == null;
        JsonObject root = new JsonObject();
        root.addProperty("comment_structure_height", "Only structures whose bounding box bottom (minY) is inside this range are processed.");
        root.addProperty(K_MIN_HEIGHT, getInt(existing, K_MIN_HEIGHT, d.minHeight()));
        root.addProperty(K_MAX_HEIGHT, getInt(existing, K_MAX_HEIGHT, d.maxHeight()));
        root.addProperty("comment_floating", "Automatic detection of flying structures (airships, planes) and ships at sea: a structure is skipped when at least 'Floating column ratio' of its footprint has more than 'Floating air gap' blocks of air below it, or when 'Water column ratio' of its footprint stands on water. A jigsaw structure placed at an absolute height (no project_start_to_heightmap) counts as an extra hint; optionally terrain_adaptation=none does too.");
        root.addProperty(K_AUTO_SKIP, getBool(existing, K_AUTO_SKIP, d.autoSkipFloating()));
        root.addProperty(K_FLOAT_GAP, getInt(existing, K_FLOAT_GAP, d.floatingAirGap()));
        root.addProperty(K_FLOAT_RATIO, getDouble(existing, K_FLOAT_RATIO, d.floatingColumnRatio()));
        root.addProperty(K_WATER_RATIO, getDouble(existing, K_WATER_RATIO, d.waterColumnRatio()));
        root.addProperty(K_SKIP_TA_NONE, getBool(existing, K_SKIP_TA_NONE, d.terrainAdaptationNoneHint()));
        root.addProperty("comment_shaping", "Terrain shaping happens before the terrain is generated, so it goes through the vanilla surface rules. Around every processed structure the ground is brought to the row its pieces rest on, raised where the terrain is lower and cleared where it is higher.");
        root.addProperty(K_SHAPING, getBool(existing, K_SHAPING, d.terrainShaping()));
        root.addProperty(K_BLEND_RADIUS, getInt(existing, K_BLEND_RADIUS, d.blendRadius()));
        root.addProperty(K_BLEND_MAX, getInt(existing, K_BLEND_MAX, d.maxBlendRadius()));
        root.addProperty(K_BLEND_PER_BLOCK, getDouble(existing, K_BLEND_PER_BLOCK, d.blendRadiusPerBlock()));
        root.addProperty(K_FLAT_MARGIN, getInt(existing, K_FLAT_MARGIN, d.flatMargin()));
        root.addProperty("comment_irregularity", "Shape irregularity (0-1) makes the outline of the shaped terrain irregular. 0 keeps a regular outline.");
        root.addProperty(K_IRREGULARITY, getDouble(existing, K_IRREGULARITY, d.shapeIrregularity()));
        root.addProperty(K_EXTRA_WIDTH, getInt(existing, K_EXTRA_WIDTH, d.shapeExtraWidth()));
        root.addProperty("comment_performance", "Performance optimizations for FreeTerraForged & WGAccel: 'FreeTerraForged fast height lookup' queries FTF's analytical 2D heightmap directly instead of 3D density raymarching; 'Fast outer slope interpolation' uses 2x2 bilinear evaluation on smooth outer slope chunks away from structure walls.");
        root.addProperty(K_FTF_FAST_HEIGHT, getBool(existing, K_FTF_FAST_HEIGHT, d.ftfFastHeight()));
        root.addProperty(K_FAST_OUTER_SLOPE, getBool(existing, K_FAST_OUTER_SLOPE, d.fastOuterSlope()));
        root.addProperty("comment_shell", "Shell settings format: \"modid:structure_file\": { radius, verticalOffset, exponentialSpeed }");
        root.add(K_SHELL, getObject(existing, K_SHELL, new JsonObject()));
        root.addProperty("comment_lists", "Id lists support: full id (modid:name), namespace.*, *, #modid:tag. Structure blacklist: never processed. Foundation blacklist: template files (.nbt) of pieces (classic and jigsaw) that never get a foundation. Force list: always processed.");
        root.add(K_STRUCT_BL, getArray(existing, K_STRUCT_BL, fresh ? arrayOf("minecraft.*") : new JsonArray()));
        root.add(K_FOUND_BL, getArray(existing, K_FOUND_BL, fresh ? arrayOf("minecraft.*") : new JsonArray()));
        root.add(K_FORCE, getArray(existing, K_FORCE, new JsonArray()));
        root.addProperty("comment_templates", "The list of structure template files known to the server is written to " + TEMPLATES_PATH.getFileName() + " at every start.");
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (BufferedWriter writer = Files.newBufferedWriter(CONFIG_PATH)) {
                GSON.toJson(root, writer);
            }
        } catch (IOException e) {
            StructureGenerationImprover.LOGGER.warn("Could not write {}: {}", CONFIG_PATH, e.toString());
        }
        writeTemplateList(server);
    }

    private static void writeTemplateList(MinecraftServer server) {
        if (server == null) {
            return;
        }
        TreeSet<String> templates = new TreeSet<>();
        try {
            server.getStructureManager().listTemplates().forEach(id -> templates.add(id.toString()));
        } catch (RuntimeException e) {
            StructureGenerationImprover.LOGGER.debug("Could not list structure templates: {}", e.toString());
            return;
        }
        ArrayList<String> lines = new ArrayList<>();
        lines.add("# Structure template files (.nbt) known to this server. Informational only, regenerated at every start.");
        lines.add("# Use these ids in the 'Foundation blacklist' of " + CONFIG_PATH.getFileName() + ".");
        lines.addAll(templates);
        try {
            Files.write(TEMPLATES_PATH, lines);
        } catch (IOException e) {
            StructureGenerationImprover.LOGGER.debug("Could not write {}: {}", TEMPLATES_PATH, e.toString());
        }
    }

    private static List<String> toStringList(JsonArray array) {
        ArrayList<String> out = new ArrayList<>();
        if (array == null) {
            return out;
        }
        for (JsonElement e : array) {
            try {
                out.add(e.getAsString());
            } catch (RuntimeException ignored) {
            }
        }
        return out;
    }

    public static void loadConfig() {
        Settings d = Settings.defaults();
        JsonObject root = readExisting();
        if (root == null || root == UNREADABLE) {
            publish(d, 0);
            return;
        }
        HashMap<ResourceLocation, ShellSettings> shells = new HashMap<>();
        JsonObject shellObj = getObject(root, K_SHELL, new JsonObject());
        for (Map.Entry<String, JsonElement> entry : shellObj.entrySet()) {
            ResourceLocation id = ResourceLocation.tryParse(entry.getKey());
            if (id == null || !entry.getValue().isJsonObject()) {
                StructureGenerationImprover.LOGGER.warn("Ignoring invalid shell entry '{}'", entry.getKey());
                continue;
            }
            JsonObject s = entry.getValue().getAsJsonObject();
            shells.put(id, new ShellSettings(getInt(s, "radius", 0), getDouble(s, "verticalOffset", 0.0), getDouble(s, "exponentialSpeed", 1.0)));
        }
        int blendMin = Math.max(4, Math.min(64, getInt(root, K_BLEND_RADIUS, d.blendRadius())));
        int blendMax = Math.max(blendMin, Math.min(96, getInt(root, K_BLEND_MAX, d.maxBlendRadius())));
        Settings settings = new Settings(
                getInt(root, K_MIN_HEIGHT, d.minHeight()),
                getInt(root, K_MAX_HEIGHT, d.maxHeight()),
                getBool(root, K_AUTO_SKIP, d.autoSkipFloating()),
                Math.max(0, getInt(root, K_FLOAT_GAP, d.floatingAirGap())),
                clamp01(getDouble(root, K_FLOAT_RATIO, d.floatingColumnRatio())),
                clamp01(getDouble(root, K_WATER_RATIO, d.waterColumnRatio())),
                getBool(root, K_SKIP_TA_NONE, d.terrainAdaptationNoneHint()),
                getBool(root, K_SHAPING, d.terrainShaping()),
                blendMin,
                blendMax,
                Math.max(0.0, Math.min(8.0, getDouble(root, K_BLEND_PER_BLOCK, d.blendRadiusPerBlock()))),
                Math.max(0, Math.min(32, getInt(root, K_FLAT_MARGIN, d.flatMargin()))),
                clamp01(getDouble(root, K_IRREGULARITY, d.shapeIrregularity())),
                Math.max(0, Math.min(32, getInt(root, K_EXTRA_WIDTH, d.shapeExtraWidth()))),
                getBool(root, K_FTF_FAST_HEIGHT, d.ftfFastHeight()),
                getBool(root, K_FAST_OUTER_SLOPE, d.fastOuterSlope()),
                IdMatcher.compile(toStringList(getArray(root, K_STRUCT_BL, null))),
                IdMatcher.compile(toStringList(getArray(root, K_FOUND_BL, null))),
                IdMatcher.compile(toStringList(getArray(root, K_FORCE, null))),
                Collections.unmodifiableMap(shells)
        );
        publish(settings, shells.size());
    }

    private static void publish(Settings settings, int shellEntries) {
        SETTINGS = settings;
        StructureFilter.clearCache();
        StructureGenerationImprover.LOGGER.info(
                "Loaded config: height [{}, {}], auto skip floating {}, ftfFastHeight {}, fastOuterSlope {}, {} blacklisted, {} foundation blacklisted, {} forced, {} shell entries",
                settings.minHeight(), settings.maxHeight(), settings.autoSkipFloating(),
                settings.ftfFastHeight(), settings.fastOuterSlope(),
                settings.structureBlacklist().raw().size(), settings.foundationBlacklist().raw().size(),
                settings.forceList().raw().size(), shellEntries);
    }

    private static double clamp01(double v) {
        return v < 0.0 ? 0.0 : Math.min(v, 1.0);
    }

    public record Settings(
            int minHeight,
            int maxHeight,
            boolean autoSkipFloating,
            int floatingAirGap,
            double floatingColumnRatio,
            double waterColumnRatio,
            boolean terrainAdaptationNoneHint,
            boolean terrainShaping,
            int blendRadius,
            int maxBlendRadius,
            double blendRadiusPerBlock,
            int flatMargin,
            double shapeIrregularity,
            int shapeExtraWidth,
            boolean ftfFastHeight,
            boolean fastOuterSlope,
            IdMatcher structureBlacklist,
            IdMatcher foundationBlacklist,
            IdMatcher forceList,
            Map<ResourceLocation, ShellSettings> shells) {

        public int blendRadiusFor(double height) {
            double r = (double) this.blendRadius + this.blendRadiusPerBlock * Math.abs(height);
            if (r < (double) this.blendRadius) {
                r = this.blendRadius;
            }
            if (r > (double) this.maxBlendRadius) {
                r = this.maxBlendRadius;
            }
            return (int) Math.round(r);
        }

        public int reachFor(double blendRadius) {
            return (int) Math.ceil((double) this.flatMargin + blendRadius * (1.0 + 0.6 * this.shapeIrregularity) + this.shapeIrregularity * (double) this.shapeExtraWidth) + 1;
        }

        public int maxReach() {
            return this.reachFor(this.maxBlendRadius);
        }

        public static Settings defaults() {
            return new Settings(
                    0, 512, true, 8, 0.8, 0.6, false, true,
                    16, 48, 1.5, 4, 0.8, 10,
                    true, true,
                    IdMatcher.compile(List.of("minecraft.*")),
                    IdMatcher.compile(List.of("minecraft.*")),
                    IdMatcher.compile(List.of()),
                    Map.of()
            );
        }
    }

    public static final class IdMatcher {
        private final boolean all;
        private final Set<String> namespaces;
        private final Set<ResourceLocation> ids;
        private final List<TagKey<Structure>> tags;
        private final List<String> raw;

        private IdMatcher(boolean all, Set<String> namespaces, Set<ResourceLocation> ids, List<TagKey<Structure>> tags, List<String> raw) {
            this.all = all;
            this.namespaces = namespaces;
            this.ids = ids;
            this.tags = tags;
            this.raw = raw;
        }

        public static IdMatcher compile(Collection<String> entries) {
            boolean all = false;
            HashSet<String> namespaces = new HashSet<>();
            HashSet<ResourceLocation> ids = new HashSet<>();
            ArrayList<TagKey<Structure>> tags = new ArrayList<>();
            ArrayList<String> raw = new ArrayList<>();
            for (String entry : entries) {
                if (entry == null) continue;
                String e = entry.trim();
                if (e.isEmpty()) continue;
                raw.add(e);
                if (e.equals("*")) {
                    all = true;
                    continue;
                }
                if (e.endsWith(".*")) {
                    namespaces.add(e.substring(0, e.length() - 2));
                    continue;
                }
                if (e.startsWith("#")) {
                    ResourceLocation rl = ResourceLocation.tryParse(e.substring(1));
                    if (rl != null) {
                        tags.add(TagKey.create(Registries.STRUCTURE, rl));
                    } else {
                        StructureGenerationImprover.LOGGER.warn("Ignoring invalid tag entry '{}' in config", e);
                    }
                    continue;
                }
                ResourceLocation rl = ResourceLocation.tryParse(e);
                if (rl != null) {
                    ids.add(rl);
                } else {
                    StructureGenerationImprover.LOGGER.warn("Ignoring invalid id entry '{}' in config", e);
                }
            }
            return new IdMatcher(all, Set.copyOf(namespaces), Set.copyOf(ids), List.copyOf(tags), List.copyOf(raw));
        }

        public boolean matchesId(ResourceLocation id) {
            if (this.all) {
                return true;
            }
            if (this.namespaces.contains(id.getNamespace())) {
                return true;
            }
            return this.ids.contains(id);
        }

        public boolean matches(ResourceLocation id, Holder<Structure> holder) {
            if (this.matchesId(id)) {
                return true;
            }
            if (holder != null) {
                for (TagKey<Structure> tag : this.tags) {
                    if (holder.is(tag)) return true;
                }
            }
            return false;
        }

        public boolean isEmpty() {
            return this.raw.isEmpty();
        }

        public List<String> raw() {
            return this.raw;
        }
    }

    public record ShellSettings(int radius, double verticalOffset, double exponentialSpeed) {
    }
}

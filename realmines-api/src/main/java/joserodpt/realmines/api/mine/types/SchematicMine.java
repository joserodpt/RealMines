package joserodpt.realmines.api.mine.types;

/*
 *  ______           ____  ____
 *  | ___ \         | |  \/  (_)
 *  | |_/ /___  __ _| | .  . |_ _ __   ___  ___
 *  |    // _ \/ _` | | |\/| | | '_ \ / _ \/ __|
 *  | |\ \  __/ (_| | | |  | | | | | |  __/\__ \
 *  \_| \_\___|\__,_|_\_|  |_/_|_| |_|\___||___/
 *
 * Licensed under the MIT License
 * @author José Rodrigues © 2019-2026
 * @link https://github.com/joserodpt/RealMines
 */

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.world.block.BlockType;
import dev.dejvokep.boostedyaml.block.implementation.Section;
import joserodpt.realmines.api.RealMinesAPI;
import joserodpt.realmines.api.config.RMConfig;
import joserodpt.realmines.api.mine.RMine;
import joserodpt.realmines.api.mine.components.MineCuboid;
import joserodpt.realmines.api.mine.components.RMBlockSet;
import joserodpt.realmines.api.mine.components.RMFailedToLoadException;
import joserodpt.realmines.api.mine.components.items.MineItem;
import joserodpt.realmines.api.mine.components.items.MineSchematicItem;
import joserodpt.realmines.api.utils.WorldEditUtils;
import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SchematicMine extends RMine {

    private String schematicFile;
    private Clipboard pasteClipboard;
    private int solidBlocks;
    private SolidMask solidMask;

    //converting from old config to new config
    public SchematicMine(String name, Section mineConfigSection) throws RMFailedToLoadException {
        super(name, mineConfigSection);

        this.schematicFile = mineConfigSection.getString("Schematic-Filename");
        this.setClipboard(this.loadSchematic(schematicFile));

        this.fillContent();
        this.processPastedBlocks();
        this.updateSigns();
    }

    //after converting from old config to new config
    public SchematicMine(String name, YamlConfiguration config) throws RMFailedToLoadException {
        super(name, config);

        this.schematicFile = config.getString("schematic");
        this.setClipboard(this.loadSchematic(schematicFile));

        if (!RMConfig.file().getBoolean("RealMines.disableMineResetOnServerStart", false)) {
            this.fillContent();
            this.processPastedBlocks();
        }
        this.updateSigns();
    }

    //new schematic mine
    public SchematicMine(String name, Location l, String schematicFile) throws RMFailedToLoadException {
        super(name, l.getWorld());

        this.schematicFile = schematicFile;
        this.getMineConfig().set("schematic", schematicFile);
        this.setPOS(l, null);
        this.saveConfig();
        this.setClipboard(this.loadSchematic(schematicFile));

        this.fillContent();
        this.processPastedBlocks();
        this.updateSigns();
    }

    private void processPastedBlocks() {
        //add default blockset if it doesn't exist
        RMBlockSet defaultBlockSet = this.getBlockSet("default");
        if (defaultBlockSet == null) {
            defaultBlockSet = addBlockSet("default");
        }

        if (defaultBlockSet.getItems().isEmpty()) {
            for (Block block : this.getMineCuboid()) {
                Material type = block.getType();
                if (type == Material.AIR) {
                    continue;
                }

                defaultBlockSet.add(new MineSchematicItem(type));
            }

            this.saveData(MineData.BLOCKS);
        }
    }

    @Override
    public List<MineItem> getBlockIcons(String blockSet) {
        processPastedBlocks(); // in case the schematic was pasted after the mine was created, we need to update the blockset
        return super.getBlockIcons(blockSet);
    }

    private void setClipboard(final Clipboard clipboard) {
        this.pasteClipboard = clipboard;
        this.solidMask = SolidMask.of(clipboard);
        this.solidBlocks = this.solidMask == null ? 0 : this.solidMask.count;
    }

    /**
     * Where a schematic has blocks, as opposed to air. Air in a schematic can never be mined, so
     * counting it kept sparse schematics (a tree farm, say) near 100% left after everything was mined
     * and stopped percentage resets from firing. It's read from the schematic, not the world, because
     * the mine isn't pasted again at startup when disableMineResetOnServerStart is on. The spots and
     * their blocks are kept too, so a recount only counts a spot whose block is still the schematic's:
     * water, lava, fire or snow that took a mined spot, or blocks players place where it has air, don't.
     */
    private static final class SolidMask {
        private final int sizeX, sizeY, sizeZ, count;
        private final BitSet solid;
        //the block at each solid spot, in the order of the set bits; null where Bukkit has no material for it
        private final Material[] blocks;
        //the (x, z) columns with at least one solid spot, indexed z * sizeX + x
        private final BitSet columns;

        private SolidMask(final int sizeX, final int sizeY, final int sizeZ, final BitSet solid, final Material[] blocks) {
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.solid = solid;
            this.blocks = blocks;
            this.count = solid.cardinality();
            this.columns = new BitSet(sizeX * sizeZ);
            for (int i = solid.nextSetBit(0); i >= 0; i = solid.nextSetBit(i + 1)) {
                this.columns.set(i % (sizeX * sizeZ));
            }
        }

        private static SolidMask of(final Clipboard clipboard) {
            if (clipboard == null) {
                return null;
            }
            final BlockVector3 min = clipboard.getRegion().getMinimumPoint();
            final BlockVector3 max = clipboard.getRegion().getMaximumPoint();
            final int sx = x(max) - x(min) + 1, sy = y(max) - y(min) + 1, sz = z(max) - z(min) + 1;
            final BitSet solid = new BitSet(sx * sy * sz);
            final Map<Integer, Material> found = new HashMap<>();
            for (final BlockVector3 point : clipboard.getRegion()) {
                final BlockType type = clipboard.getBlock(point).getBlockType();
                if (!type.getMaterial().isAir()) {
                    final int index = ((y(point) - y(min)) * sz + (z(point) - z(min))) * sx + (x(point) - x(min));
                    solid.set(index);
                    found.put(index, adapt(type));
                }
            }
            final Material[] blocks = new Material[found.size()];
            int rank = 0;
            for (int i = solid.nextSetBit(0); i >= 0; i = solid.nextSetBit(i + 1)) {
                blocks[rank++] = found.get(i);
            }
            return new SolidMask(sx, sy, sz, solid, blocks);
        }

        private static Material adapt(final BlockType type) {
            try {
                return BukkitAdapter.adapt(type);
            } catch (final RuntimeException e) {
                return null;
            }
        }
    }

    //blocks also vanish with no event to count them by (vines once their leaves decay, crops a trampling
    //took, fire, water), so a while after blocks change the mine counts what is still standing. Once per
    //burst of changes, and at most every few seconds: each count copies the mine's chunks on the main thread
    private static final long RECOUNT_DELAY_TICKS = 100L;
    private static final long RECOUNT_DELAY_MS = RECOUNT_DELAY_TICKS * 50L;
    private boolean recountPending;
    //bumped by every reset and clear, so a count of the world from before one is thrown away
    private int contentsGeneration;
    private long lastContentsReset;
    //a cleared mine stays empty on purpose until it's reset; counting it would only find it mined out
    private boolean cleared;

    @Override
    protected void onBlocksChanged() {
        this.scheduleRecount();
    }

    @Override
    protected void onContentsReset(final boolean cleared) {
        ++this.contentsGeneration;
        this.lastContentsReset = System.currentTimeMillis();
        this.cleared = cleared;
    }

    /** Recounts what's left of this mine a few seconds from now, once for every burst of changes. */
    public void scheduleRecount() {
        if (this.recountPending || this.cleared || this.solidMask == null || RealMinesAPI.getInstance() == null) {
            return;
        }
        final Plugin plugin = RealMinesAPI.getInstance().getPlugin();
        if (!plugin.isEnabled()) {
            return;
        }
        this.recountPending = true;
        Bukkit.getScheduler().runTaskLater(plugin, this::recount, RECOUNT_DELAY_TICKS);
    }

    /**
     * Takes snapshots of the chunks that hold the schematic's blocks here, counts the blocks still
     * standing in them off the main thread, and sets the mined count from that back on it.
     */
    private void recount() {
        this.recountPending = false;
        if (this.cleared) {
            return;
        }
        //a reset that just ran may still be pasting (FastAsyncWorldEdit pastes over several ticks):
        //counting now could find it half empty and reset it again
        if (System.currentTimeMillis() - this.lastContentsReset < RECOUNT_DELAY_MS) {
            this.scheduleRecount();
            return;
        }

        final SolidMask mask = this.solidMask;
        final MineCuboid cuboid = this.getMineCuboid();
        final World world = cuboid == null ? null : cuboid.getWorld();
        //a mine that isn't exactly where its schematic was pasted can't be matched spot for spot
        if (mask == null || world == null || cuboid.getSizeX() != mask.sizeX || cuboid.getSizeY() != mask.sizeY || cuboid.getSizeZ() != mask.sizeZ) {
            return;
        }

        final int lowX = cuboid.getLowerX(), lowY = cuboid.getLowerY(), lowZ = cuboid.getLowerZ();
        final Map<Long, ChunkSnapshot> chunks = new HashMap<>();
        for (int c = mask.columns.nextSetBit(0); c >= 0; c = mask.columns.nextSetBit(c + 1)) {
            final int cx = (lowX + c % mask.sizeX) >> 4, cz = (lowZ + c / mask.sizeX) >> 4;
            final long key = chunkKey(cx, cz);
            if (chunks.containsKey(key)) {
                continue;
            }
            //nobody can be changing a chunk that isn't loaded; loading it just to count is not worth it
            if (!world.isChunkLoaded(cx, cz)) {
                return;
            }
            chunks.put(key, world.getChunkAt(cx, cz).getChunkSnapshot(false, false, false));
        }

        final int generation = this.contentsGeneration;
        final Plugin plugin = RealMinesAPI.getInstance().getPlugin();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            int standing = 0, rank = 0;
            for (int i = mask.solid.nextSetBit(0); i >= 0; i = mask.solid.nextSetBit(i + 1), ++rank) {
                final int dx = i % mask.sizeX;
                final int dz = (i / mask.sizeX) % mask.sizeZ;
                final int dy = i / (mask.sizeX * mask.sizeZ);
                final int wx = lowX + dx, wy = lowY + dy, wz = lowZ + dz;
                final ChunkSnapshot chunk = chunks.get(chunkKey(wx >> 4, wz >> 4));
                if (chunk == null) {
                    continue;
                }
                final Material there = chunk.getBlockType(wx & 15, wy, wz & 15);
                final Material expected = mask.blocks[rank];
                //CAVE_AIR and VOID_AIR are air too; a block Bukkit has no material for counts while it isn't air
                if (expected != null ? there == expected : !there.name().endsWith("AIR")) {
                    ++standing;
                }
            }
            final int mined = mask.count - standing;
            //the server stopped, or RealMines was disabled, while this was counting
            if (!plugin.isEnabled()) {
                return;
            }
            try {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    //skipped if the mine was deleted, reloaded into a new one, reset or cleared meanwhile
                    if (RealMinesAPI.getInstance().getMineManager().getMine(this.getName()) == this && this.solidMask == mask
                            && this.contentsGeneration == generation && !this.cleared) {
                        this.setMinedBlocksFromWorld(mined);
                    }
                });
            } catch (final IllegalPluginAccessException ignored) {
                //disabled between the check and here
            }
        });
    }

    //getX() and friends are deprecated on WorldEdit 7.3 and x() doesn't exist on 7.2; dot works on both
    private static int x(final BlockVector3 v) {
        return (int) v.dot(BlockVector3.UNIT_X);
    }

    private static int y(final BlockVector3 v) {
        return (int) v.dot(BlockVector3.UNIT_Y);
    }

    private static int z(final BlockVector3 v) {
        return (int) v.dot(BlockVector3.UNIT_Z);
    }

    private static long chunkKey(final int cx, final int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    @Override
    public int getBlockCount() {
        //an unreadable or all-air schematic falls back to the region's volume
        return this.solidBlocks > 0 ? this.solidBlocks : super.getBlockCount();
    }

    @Override
    public void fillContent() {
        this.placeSchematic(this.pasteClipboard, this.getPOS1());
        super.fillFaces();
    }

    @Override
    public RMine.Type getType() {
        return Type.SCHEMATIC;
    }

    public String getSchematicFilename() {
        return this.schematicFile;
    }

    //WORLD EDIT UTILS
    public Clipboard loadSchematic(final String name) {
        return WorldEditUtils.loadSchematic(name);
    }

    public void placeSchematic(final Clipboard clipboard, final Location loc) {
        final Location[] pasted = WorldEditUtils.pasteSchematic(clipboard, loc);
        if (pasted != null) {
            this.setPOS(pasted[0], pasted[1]);
        }
    }

    @Override
    public void clearContents() {
        if (RMConfig.file().getBoolean("RealMines.useWorldEditForBlockPlacement")) {
            BlockVector3 point1 = BlockVector3.at(this.getMineCuboid().getPOS1().getX(), this.getMineCuboid().getPOS1().getY(), this.getMineCuboid().getPOS1().getZ());
            BlockVector3 point2 = BlockVector3.at(this.getMineCuboid().getPOS2().getX(), this.getMineCuboid().getPOS2().getY(), this.getMineCuboid().getPOS2().getZ());

            WorldEditUtils.setBlocks(new CuboidRegion(BukkitAdapter.adapt(this.getWorld()), point1, point2),
                    BukkitAdapter.adapt(Material.AIR.createBlockData()));
        } else {
            this.getMineCuboid().clear();
        }
    }
}

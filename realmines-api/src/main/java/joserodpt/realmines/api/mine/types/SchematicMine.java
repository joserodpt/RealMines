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
     * the mine isn't pasted again at startup when disableMineResetOnServerStart is on. The spots are
     * kept too, so a recount only looks at the schematic's own blocks: whatever stands where it has
     * air (left by a paste that skips air, or placed by players) never counts.
     */
    private static final class SolidMask {
        private final int sizeX, sizeY, sizeZ, count;
        private final BitSet solid;

        private SolidMask(final int sizeX, final int sizeY, final int sizeZ, final BitSet solid) {
            this.sizeX = sizeX;
            this.sizeY = sizeY;
            this.sizeZ = sizeZ;
            this.solid = solid;
            this.count = solid.cardinality();
        }

        private static SolidMask of(final Clipboard clipboard) {
            if (clipboard == null) {
                return null;
            }
            final BlockVector3 min = clipboard.getRegion().getMinimumPoint();
            final BlockVector3 max = clipboard.getRegion().getMaximumPoint();
            final int sx = x(max) - x(min) + 1, sy = y(max) - y(min) + 1, sz = z(max) - z(min) + 1;
            final BitSet solid = new BitSet(sx * sy * sz);
            for (final BlockVector3 point : clipboard.getRegion()) {
                if (!clipboard.getBlock(point).getBlockType().getMaterial().isAir()) {
                    solid.set(((y(point) - y(min)) * sz + (z(point) - z(min))) * sx + (x(point) - x(min)));
                }
            }
            return new SolidMask(sx, sy, sz, solid);
        }
    }

    //blocks also vanish with no event to count them by (vines once their leaves decay, crops a trampling
    //took, fire, water), so a while after blocks change the mine counts what is still standing
    private static final long RECOUNT_DELAY_TICKS = 40L;
    private boolean recountPending;

    @Override
    protected void onBlocksChanged() {
        this.scheduleRecount();
    }

    /** Recounts what's left of this mine a couple of seconds from now, once for every burst of changes. */
    public void scheduleRecount() {
        if (this.recountPending || this.solidMask == null || RealMinesAPI.getInstance() == null) {
            return;
        }
        this.recountPending = true;
        Bukkit.getScheduler().runTaskLater(RealMinesAPI.getInstance().getPlugin(), this::recount, RECOUNT_DELAY_TICKS);
    }

    /**
     * Takes snapshots of the mine's chunks here, counts the schematic's blocks still standing in them off
     * the main thread, and sets the mined count from that back on it.
     */
    private void recount() {
        this.recountPending = false;
        final SolidMask mask = this.solidMask;
        final MineCuboid cuboid = this.getMineCuboid();
        final World world = cuboid == null ? null : cuboid.getWorld();
        //a mine that isn't exactly where its schematic was pasted can't be matched spot for spot
        if (mask == null || world == null || cuboid.getSizeX() != mask.sizeX || cuboid.getSizeY() != mask.sizeY || cuboid.getSizeZ() != mask.sizeZ) {
            return;
        }

        final int lowX = cuboid.getLowerX(), lowY = cuboid.getLowerY(), lowZ = cuboid.getLowerZ();
        final Map<Long, ChunkSnapshot> chunks = new HashMap<>();
        for (int cx = lowX >> 4; cx <= cuboid.getUpperX() >> 4; ++cx) {
            for (int cz = lowZ >> 4; cz <= cuboid.getUpperZ() >> 4; ++cz) {
                //nobody can be changing a chunk that isn't loaded; loading it just to count is not worth it
                if (!world.isChunkLoaded(cx, cz)) {
                    return;
                }
                chunks.put(chunkKey(cx, cz), world.getChunkAt(cx, cz).getChunkSnapshot(false, false, false));
            }
        }

        final Plugin plugin = RealMinesAPI.getInstance().getPlugin();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            int standing = 0;
            for (int i = mask.solid.nextSetBit(0); i >= 0; i = mask.solid.nextSetBit(i + 1)) {
                final int dx = i % mask.sizeX;
                final int dz = (i / mask.sizeX) % mask.sizeZ;
                final int dy = i / (mask.sizeX * mask.sizeZ);
                final int wx = lowX + dx, wy = lowY + dy, wz = lowZ + dz;
                final ChunkSnapshot chunk = chunks.get(chunkKey(wx >> 4, wz >> 4));
                //CAVE_AIR and VOID_AIR are air too
                if (chunk != null && !chunk.getBlockType(wx & 15, wy, wz & 15).name().endsWith("AIR")) {
                    ++standing;
                }
            }
            final int mined = mask.count - standing;
            Bukkit.getScheduler().runTask(plugin, () -> {
                //skipped if the mine was deleted, or reloaded into a new one, meanwhile
                if (RealMinesAPI.getInstance().getMineManager().getMine(this.getName()) == this && this.solidMask == mask) {
                    this.setMinedBlocksFromWorld(mined);
                }
            });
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

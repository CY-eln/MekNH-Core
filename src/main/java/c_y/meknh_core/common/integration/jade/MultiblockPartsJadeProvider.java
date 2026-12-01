package c_y.meknh_core.common.integration.jade;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.multiblock.MultiblockControllerBlockEntity;
import c_y.meknh_core.api.multiblock.MultiblockPart;
import c_y.meknh_core.api.multiblock.MultiblockPartBlockEntity;
import mekanism.api.SerializationConstants;
import mekanism.common.integration.lookingat.jade.JadeLookingAtHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IServerDataProvider;

/**
 * 控制器 Jade：把每个仓室的流体/化学品/能量一起发给客户端。
 *
 * <p>格雷的多方块控制器也是这么做的：看控制器就能看到所有仓室的存量，不用一个个去点。</p>
 *
 * <p>直接写进 Mek 的 {@code MEK_DATA}，复用 Mek 自己的 Jade 渲染器。
 * 物品不在这里处理：控制器已经暴露了只读的物品能力，
 * Jade 自带的物品组件会自己画图标。</p>
 */
public final class MultiblockPartsJadeProvider implements IServerDataProvider<BlockAccessor> {

    public static final MultiblockPartsJadeProvider INSTANCE = new MultiblockPartsJadeProvider();

    private static final ResourceLocation UID = MekNHCore.rl("part_contents");

    private MultiblockPartsJadeProvider() {
    }

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    @Override
    public void appendServerData(CompoundTag data, BlockAccessor accessor) {
        if (!(accessor.getBlockEntity() instanceof MultiblockControllerBlockEntity controller)
                || !controller.isFormed()) {
            return;
        }
        Level level = accessor.getLevel();
        ListTag merged = new ListTag();
        ListTag existing = data.getList(SerializationConstants.MEK_DATA, Tag.TAG_COMPOUND);
        for (int index = 0; index < existing.size(); index++) {
            merged.add(existing.getCompound(index).copy());
        }
        for (MultiblockPart part : controller.parts()) {
            if (!(part instanceof MultiblockPartBlockEntity hatch)) {
                continue;
            }
            JadeLookingAtHelper helper = new JadeLookingAtHelper(level.registryAccess());
            if (!MeknhTankJadeDataProvider.addPartContents(helper, hatch, false, false)) {
                continue;
            }
            JadeLookingAtHelper header = new JadeLookingAtHelper(level.registryAccess());
            header.addText(Component.translatable("multiblock.meknh_core.part." + hatch.partType().id()));
            CompoundTag headerTag = new CompoundTag();
            header.finalizeData(headerTag);
            append(merged, headerTag);

            CompoundTag contents = new CompoundTag();
            helper.finalizeData(contents);
            append(merged, contents);
        }
        if (!merged.isEmpty()) {
            data.put(SerializationConstants.MEK_DATA, merged);
        }
    }

    private static void append(ListTag target, CompoundTag source) {
        ListTag elements = source.getList(SerializationConstants.MEK_DATA, Tag.TAG_COMPOUND);
        for (int index = 0; index < elements.size(); index++) {
            target.add(elements.getCompound(index).copy());
        }
    }
}

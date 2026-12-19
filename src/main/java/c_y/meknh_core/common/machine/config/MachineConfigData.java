package c_y.meknh_core.common.machine.config;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/**
 * 配置卡携带的机器配置快照。
 *
 * <p>只包含可复制的设置：各类传输的侧面配置、自动弹出、红石模式、严格输入、
 * 输入/输出颜色和蒸汽机器的排气面。物品、流体、能量、处理进度和安全设置
 * 都不属于配置卡数据。</p>
 *
 * <p>数据写在卡片根标签的 {@code meknh_core} 子标签中，避免与 Mekanism
 * 自己写入的 {@code type}/{@code name} 等字段冲突。</p>
 */
public final class MachineConfigData {

    /** 卡片数据中本模组使用的子标签。 */
    public static final String CARD_ROOT = "meknh_core";
    /** 当前配置数据格式；不认识的版本按不兼容处理，避免破坏机器设置。 */
    public static final int FORMAT_VERSION = 1;
    /** 明确表示没有设置排气口。 */
    public static final String NO_EXHAUST = "none";

    private static final int FACE_COUNT = Direction.values().length;
    private static final int TYPE_COUNT = MachineConfigType.VALUES.length;

    private final SideMode[] sideModes;
    private final boolean[] autoEject;
    private final RedstoneMode redstoneMode;
    private final boolean strictInput;
    private final int outputColor;
    private final int[] inputColors;
    @Nullable
    private final Direction exhaustSide;

    private MachineConfigData(SideMode[] sideModes, boolean[] autoEject, RedstoneMode redstoneMode,
                              boolean strictInput, int outputColor, int[] inputColors,
                              @Nullable Direction exhaustSide) {
        this.sideModes = sideModes;
        this.autoEject = autoEject;
        this.redstoneMode = redstoneMode;
        this.strictInput = strictInput;
        this.outputColor = outputColor;
        this.inputColors = inputColors;
        this.exhaustSide = exhaustSide;
    }

    /**
     * 从方块实体的当前设置生成一个独立快照。
     */
    public static MachineConfigData capture(SideMode[][] sideModes, boolean[] autoEject,
                                            RedstoneMode redstoneMode, boolean strictInput,
                                            int outputColor, int[] inputColors,
                                            @Nullable Direction exhaustSide) {
        if (sideModes.length != TYPE_COUNT || autoEject.length != TYPE_COUNT
                || inputColors.length != FACE_COUNT) {
            throw new IllegalArgumentException("Invalid machine configuration array sizes");
        }
        SideMode[] modes = new SideMode[TYPE_COUNT * FACE_COUNT];
        for (int type = 0; type < TYPE_COUNT; type++) {
            if (sideModes[type] == null || sideModes[type].length != FACE_COUNT) {
                throw new IllegalArgumentException("Invalid side configuration row");
            }
            for (int face = 0; face < FACE_COUNT; face++) {
                SideMode mode = sideModes[type][face];
                modes[type * FACE_COUNT + face] = mode == null ? SideMode.NONE : mode;
            }
        }
        return new MachineConfigData(modes, autoEject.clone(),
                redstoneMode == null ? RedstoneMode.DISABLED : redstoneMode, strictInput,
                normalizeColor(outputColor), normalizeColors(inputColors), exhaustSide);
    }

    /**
     * 读取卡片根标签中的本模组数据。
     *
     * @return 校验通过的数据；不是本模组数据、版本不支持或内容不完整时返回 {@code null}
     */
    @Nullable
    public static MachineConfigData read(@Nullable CompoundTag cardTag) {
        if (cardTag == null || !cardTag.contains(CARD_ROOT, Tag.TAG_COMPOUND)) {
            return null;
        }
        CompoundTag data = cardTag.getCompound(CARD_ROOT);
        if (!data.contains("Version", Tag.TAG_INT) || data.getInt("Version") != FORMAT_VERSION
                || !data.contains("SideModes", Tag.TAG_BYTE_ARRAY)
                || !data.contains("AutoEject", Tag.TAG_BYTE_ARRAY)
                || !data.contains("RedstoneMode", Tag.TAG_INT)
                || !data.contains("StrictInput", Tag.TAG_BYTE)
                || !data.contains("OutputColor", Tag.TAG_INT)
                || !data.contains("InputColors", Tag.TAG_INT_ARRAY)) {
            return null;
        }

        byte[] sides = data.getByteArray("SideModes");
        if (sides.length != TYPE_COUNT * FACE_COUNT) {
            return null;
        }
        SideMode[] modes = new SideMode[sides.length];
        int modeCount = SideMode.values().length;
        for (int index = 0; index < sides.length; index++) {
            int ordinal = sides[index];
            if (ordinal < 0 || ordinal >= modeCount) {
                return null;
            }
            modes[index] = SideMode.values()[ordinal];
        }

        byte[] eject = data.getByteArray("AutoEject");
        if (eject.length != TYPE_COUNT) {
            return null;
        }
        boolean[] autoEject = new boolean[TYPE_COUNT];
        for (int index = 0; index < eject.length; index++) {
            if (eject[index] != 0 && eject[index] != 1) {
                return null;
            }
            autoEject[index] = eject[index] == 1;
        }

        int redstoneOrdinal = data.getInt("RedstoneMode");
        RedstoneMode[] redstoneModes = RedstoneMode.values();
        if (redstoneOrdinal < 0 || redstoneOrdinal >= redstoneModes.length) {
            return null;
        }

        int outputColor = data.getInt("OutputColor");
        if (outputColor < 0 || outputColor > 15) {
            return null;
        }
        int[] colors = data.getIntArray("InputColors");
        if (colors.length != FACE_COUNT) {
            return null;
        }
        for (int color : colors) {
            if (color < 0 || color > 15) {
                return null;
            }
        }

        Direction exhaustSide = null;
        if (data.contains("ExhaustSide", Tag.TAG_STRING)) {
            String exhaustName = data.getString("ExhaustSide");
            if (!NO_EXHAUST.equals(exhaustName)) {
                exhaustSide = Direction.byName(exhaustName);
                if (exhaustSide == null) {
                    return null;
                }
            }
        } else if (data.contains("ExhaustSide")) {
            return null;
        }

        return new MachineConfigData(modes, autoEject, redstoneModes[redstoneOrdinal],
                data.getBoolean("StrictInput"), outputColor, colors.clone(), exhaustSide);
    }

    /**
     * 把快照写成一个新的卡片数据标签（调用方还需自行写入 {@code type}/{@code name}）。
     */
    public CompoundTag toTag() {
        CompoundTag cardTag = new CompoundTag();
        CompoundTag data = new CompoundTag();
        data.putInt("Version", FORMAT_VERSION);

        byte[] sides = new byte[this.sideModes.length];
        for (int index = 0; index < this.sideModes.length; index++) {
            sides[index] = (byte) this.sideModes[index].ordinal();
        }
        data.putByteArray("SideModes", sides);

        byte[] eject = new byte[this.autoEject.length];
        for (int index = 0; index < this.autoEject.length; index++) {
            eject[index] = (byte) (this.autoEject[index] ? 1 : 0);
        }
        data.putByteArray("AutoEject", eject);

        data.putInt("RedstoneMode", this.redstoneMode.ordinal());
        data.putBoolean("StrictInput", this.strictInput);
        data.putInt("OutputColor", this.outputColor);
        data.putIntArray("InputColors", this.inputColors);
        data.putString("ExhaustSide",
                this.exhaustSide == null ? NO_EXHAUST : this.exhaustSide.getSerializedName());
        cardTag.put(CARD_ROOT, data);
        return cardTag;
    }

    public SideMode sideMode(MachineConfigType type, Direction side) {
        return this.sideModes[type.ordinal() * FACE_COUNT + side.ordinal()];
    }

    public boolean autoEject(MachineConfigType type) {
        return this.autoEject[type.ordinal()];
    }

    public RedstoneMode redstoneMode() {
        return this.redstoneMode;
    }

    public boolean strictInput() {
        return this.strictInput;
    }

    public int outputColor() {
        return this.outputColor;
    }

    public int inputColor(Direction side) {
        return this.inputColors[side.ordinal()];
    }

    @Nullable
    public Direction exhaustSide() {
        return this.exhaustSide;
    }

    private static int normalizeColor(int color) {
        return Math.floorMod(color, 16);
    }

    private static int[] normalizeColors(int[] colors) {
        int[] normalized = new int[colors.length];
        for (int index = 0; index < colors.length; index++) {
            normalized[index] = normalizeColor(colors[index]);
        }
        return normalized;
    }
}

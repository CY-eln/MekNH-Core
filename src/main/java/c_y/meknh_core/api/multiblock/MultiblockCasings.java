package c_y.meknh_core.api.multiblock;

import c_y.meknh_core.MekNHCore;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * 「可替换外壳」表：仓室成型后不再保留自己的外壳，而是换成<b>它替换掉的那个方块</b>的外观。
 *
 * <p>对齐格雷的做法：多方块结构里，仓室占的是某个外壳方块的位置，成型后就应该长得和那个方块一致
 * （占的是火箱的位置就用火箱外壳，占的是蒸汽机器外壳就用蒸汽机器外壳）。</p>
 *
 * <p>索引与 {@link MultiblockPartBlock#CASING} 一致：{@code 0} = 不替换，{@code 1..N} 对应下表顺序。</p>
 */
public final class MultiblockCasings {

    /**
     * 一个可替换外壳的贴图信息。
     *
     * @param block    被替换掉的方块（用于查表与 CTM 判定）
     * @param side     侧面贴图
     * @param top      顶面贴图（{@code null} = 与侧面相同）
     * @param bottom   底面贴图（{@code null} = 与侧面相同）
     * @param ctm      这张贴图是否带 CTM 元数据（需要模型加载器配合）
     * @param emissive 运行时的自发光覆盖层（例如燃烧室的火焰 bloom）；
     *                 {@code null} = 这个外壳没有“点火”外观，仓室用它时不会跟着变亮
     */
    public record Casing(ResourceLocation block, ResourceLocation side,
                         @Nullable ResourceLocation top, @Nullable ResourceLocation bottom, boolean ctm,
                         @Nullable ResourceLocation emissive) {

        /**
         * 是否是单一贴图（六面相同）。
         */
        public boolean singleTexture() {
            return this.top == null && this.bottom == null;
        }

        /**
         * 这个外壳被仓室占用后，运行时是否有一层跟着控制器点火的发光贴图。
         */
        public boolean hasEmissive() {
            return this.emissive != null;
        }
    }

    private static final List<Casing> CASINGS = List.of(
            new Casing(rl("steam_machine_casing"), rl("block/casings/solid/steam_machine_casing"),
                    null, null, true, null),
            new Casing(rl("bronze_firebox_casing"), rl("block/casings/firebox/bronze_firebox_casing"),
                    rl("block/casings/solid/steam_machine_casing"),
                    rl("block/casings/solid/steam_machine_casing"), true,
                    rl("block/casings/firebox/bronze_firebox_casing_bloom")),
            new Casing(rl("coke_oven_bricks"), rl("block/casings/solid/machine_coke_bricks"), null, null, false, null),
            new Casing(rl("primitive_blast_furnace_bricks"), rl("block/casings/solid/machine_primitive_bricks"),
                    null, null, false, null),
            new Casing(rl("treated_wood_frame"), rl("block/material_sets/treated_wood/frame_gt"),
                    null, null, false, null),
            new Casing(rl("pump_deck"), rl("block/casings/pump_deck/side"),
                    rl("block/casings/pump_deck/top"), rl("block/casings/pump_deck/bottom"), false, null),
            new Casing(rl("bronze_brick_casing"), rl("block/casings/steam/bricked_bronze/side"),
                    rl("block/casings/steam/bricked_bronze/top"),
                    rl("block/casings/steam/bricked_bronze/bottom"), false, null)
    );

    private MultiblockCasings() {
    }

    /**
     * {@code CASING} 属性只允许 0..7，表长不能超过 7。
     */
    static {
        if (CASINGS.size() > 7) {
            throw new IllegalStateException("MultiblockCasings supports at most 7 entries, got " + CASINGS.size());
        }
    }

    private static ResourceLocation rl(String path) {
        return MekNHCore.rl(path);
    }

    /**
     * 全部可替换外壳，顺序即 {@code CASING} 的取值。
     */
    public static List<Casing> all() {
        return CASINGS;
    }

    /**
     * 索引对应的外壳；越界返回 {@code null}。
     */
    @Nullable
    public static Casing byIndex(int index) {
        return index >= 1 && index <= CASINGS.size() ? CASINGS.get(index - 1) : null;
    }

    /**
     * 方块对应的 {@code CASING} 值；不在表里（或为 {@code null}）返回 {@code 0}。
     */
    public static int index(@Nullable ResourceLocation blockId) {
        if (blockId == null) {
            return 0;
        }
        for (int i = 0; i < CASINGS.size(); i++) {
            if (CASINGS.get(i).block().equals(blockId)) {
                return i + 1;
            }
        }
        return 0;
    }

    /**
     * 结构格子里「原本应该是」的方块；不是精确方块规则（标签/空气/任意）时返回 {@code null}。
     */
    @Nullable
    public static ResourceLocation baseBlock(MultiblockStructure.Cell cell) {
        return cell.matcher() instanceof MultiblockMatcher.Exact exact ? exact.blockId() : null;
    }
}

package c_y.meknh_core.api.pipe;

/**
 * 本项目管道的方块标记。
 *
 * <p>实现这个接口的方块会使用九宫格配置连接，并参与「放置管道自动连接、默认不连接」
 * 的逻辑。新的管道只需让方块实现本接口，并让对应方块实体实现
 * {@link PipeConnectionAccess}，即可接入工具九宫格；如果是 Mekanism 的传输器，
 * 对应的方块实体已经通过 mixin 自动实现了连接访问接口。</p>
 */
public interface PipeBlock {
}

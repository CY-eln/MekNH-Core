package c_y.meknh_core.client.ctm;

import java.util.ArrayDeque;
import java.util.Deque;
import org.jetbrains.annotations.Nullable;

/**
 * 当前正在计算连接信息的 CTM 贴图。
 *
 * <p>CTM 的 {@code ConnectionCheck#stateComparator} 只拿到「方块 A、方块 B、方向」，拿不到「这次
 * 算的是哪张贴图」，于是没法区分「燃烧室顶/底面（用外壳贴图，该连）」和「燃烧室侧面（用炉窗贴图，
 * 不该连）」。这里在 CTM 构造上下文 / 变换面片时把当前贴图压栈，比较器就能读到。</p>
 *
 * <p>用栈而不是单值：老式 CTM 在 {@code TextureContextCTM} 构造里就先算一遍连接，而上下文本身
 * 又可能在某张贴图的 {@code transformQuad} 内部被创建，压栈/弹栈必须能嵌套。</p>
 *
 * <p>放在 mixin 包外面：mixin 配置声明的包是「mixin 专用」，里面的类不能被普通字节码直接引用，
 * 否则会抛 {@code IllegalClassLoadError}。</p>
 */
public final class CurrentCtmTexture {

    private static final ThreadLocal<Deque<Object>> STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void push(Object texture) {
        STACK.get().push(texture);
    }

    public static void pop() {
        Deque<Object> stack = STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        if (stack.isEmpty()) {
            STACK.remove();
        }
    }

    @Nullable
    public static Object get() {
        return STACK.get().peek();
    }

    private CurrentCtmTexture() {
    }
}

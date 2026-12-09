package com.example.staterecyclerview;

import androidx.annotation.NonNull;

/**
 * 加载视觉策略：决定 LOADING 阶段是否使用全屏骨架。
 * <p>
 * 数据层通过 {@link Resource#loading(boolean)} 逐次表达意图；
 * 本策略是控件侧对该意图的裁剪，绑定在一次 bind 上，不是"单次加载"开关。
 * <p>
 * AUTO   —— 默认、推荐：数据层要求骨架，或从未成功展示过非空内容时，显示骨架；
 *           否则保留已有内容并显示刷新动画。
 * ALWAYS —— 每次 LOADING 都强制骨架，忽略数据层意图。
 *           注意：下拉刷新也会被骨架覆盖，只适合强制整页重载的页面。
 * NEVER  —— 每次 LOADING 都不出骨架，只保留已有内容 + 刷新动画。
 *           注意：冷启动时尚无内容，会短暂显示空列表 + 刷新动画。
 */
public enum FirstLoadStrategy {
    AUTO,
    ALWAYS,
    NEVER;

    @NonNull
    public static FirstLoadStrategy getDefault() {
        return AUTO;
    }
}

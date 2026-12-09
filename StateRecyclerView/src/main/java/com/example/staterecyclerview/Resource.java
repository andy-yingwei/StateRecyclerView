package com.example.staterecyclerview;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 列表加载结果的统一契约。
 * LOADING 可携带 skeleton 意图：true = 希望整页骨架；false = 希望保留内容 + 刷新动画。
 * SUCCESS / ERROR 为终态；data 仅 SUCCESS 有效。
 */
public class Resource<T> {
    public enum Status { LOADING, SUCCESS, ERROR }

    @NonNull public final Status status;
    @Nullable public final T data;
    public final boolean skeleton;

    private Resource(@NonNull Status status, @Nullable T data, boolean skeleton) {
        this.status = status;
        this.data = data;
        this.skeleton = skeleton;
    }

    /** 兼容旧调用：不带意图，等价 loading(false)；AUTO 下冷启动仍会兜底出骨架 */
    @NonNull
    public static <T> Resource<T> loading() {
        return loading(false);
    }

    /** @param skeleton 本次 LOADING 是否希望显示全屏骨架 */
    @NonNull
    public static <T> Resource<T> loading(boolean skeleton) {
        return new Resource<>(Status.LOADING, null, skeleton);
    }

    @NonNull
    public static <T> Resource<T> success(@NonNull T data) {
        return new Resource<>(Status.SUCCESS, data, false);
    }

    @NonNull
    public static <T> Resource<T> error() {
        return new Resource<>(Status.ERROR, null, false);
    }

    public boolean isLoading() { return status == Status.LOADING; }
    public boolean isSuccess() { return status == Status.SUCCESS; }
    public boolean isError()   { return status == Status.ERROR; }

    /** 仅 LOADING 有意义：数据层是否要求骨架 */
    public boolean isSkeleton() { return status == Status.LOADING && skeleton; }
}

package com.example.staterecyclerview;

import androidx.annotation.NonNull;

/**
 * 列表状态机：唯一持有 ViewState 与"本次 loading 是否用骨架"的地方。
 * <p>
 * 不设 token：唯一驱动源是 LiveData，单值串行分发，天然不会乱序。
 * 旧的 token 机制是为"手动 API + 任意回调"准备的，删掉手动 API 后它只剩
 * 「bind 本地副本 / 状态机 currentToken 两套号不同步」这个根因，故一并移除。
 * <p>
 * current 初始为 CONTENT，对应 init() 后"只显示列表、其余层 GONE"的默认可见态；
 * 首次加载判定不再依赖它，改用 hasLoadedContent。
 */
class ListStateMachine {

    @NonNull private ViewState current = ViewState.CONTENT;
    private boolean skeletonLoading = false;
    private boolean hasLoadedContent = false;

    @NonNull private OnStateChangeListener listener = (n, o) -> {};

    interface OnStateChangeListener {
        void onChanged(@NonNull ViewState newState, @NonNull ViewState oldState);
    }

    void setOnStateChangeListener(@NonNull OnStateChangeListener l) {
        this.listener = l;
    }

    @NonNull ViewState getCurrent() { return current; }

    /** 当前是否处于"骨架式"LOADING */
    boolean isSkeletonLoading() {
        return current == ViewState.LOADING && skeletonLoading;
    }

    /** 是否曾成功展示过非空内容；用于 AUTO 判断"是否有内容可保留" */
    boolean hasLoadedContent() { return hasLoadedContent; }

    void beginLoad(boolean skeleton) {
        this.skeletonLoading = skeleton;
        transit(ViewState.LOADING);
    }

    void submitData(boolean empty) {
        this.skeletonLoading = false;
        this.hasLoadedContent = !empty;
        transit(empty ? ViewState.EMPTY : ViewState.CONTENT);
    }

    void submitError() {
        this.skeletonLoading = false;
        transit(ViewState.ERROR);
    }

    /**
     * 同态也通知：连续两次 LOADING（骨架 → 非骨架 或反向）状态名相同，
     * 但视觉必须重渲染；各态 renderState 均幂等。
     */
    private void transit(@NonNull ViewState next) {
        ViewState old = current;
        current = next;
        listener.onChanged(current, old);
    }
}

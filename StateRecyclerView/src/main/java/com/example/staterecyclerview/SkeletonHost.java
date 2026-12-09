package com.example.staterecyclerview;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;

import com.facebook.shimmer.ShimmerFrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * 骨架屏宿主：挂到父 FrameLayout 上并叠层铺满。
 * 递归收集子树里的所有 ShimmerFrameLayout，由 show/hide 统一启停扫光；
 * 无论骨架根本身是 shimmer 容器，还是每一行各自 shimmer，都能被管控。
 * <p>
 * 自定义骨架布局里的 ShimmerFrameLayout 请写 app:shimmer_auto_start="false"，
 * 否则 inflate 后它会自行起动画，绕开宿主管控。
 */
public class SkeletonHost {

    @NonNull private final View skeletonView;
    @NonNull private final List<ShimmerFrameLayout> shimmers = new ArrayList<>();
    private boolean showing = false;

    public SkeletonHost(@NonNull FrameLayout parent) {
        this(parent, R.layout.layout_srv_skeleton, new SrvThemeContext(parent.getContext()));
    }

    public SkeletonHost(@NonNull FrameLayout parent, @LayoutRes int layoutRes) {
        this(parent, layoutRes, new SrvThemeContext(parent.getContext()));
    }

    /** @param themeCtx 用于 inflate 骨架布局 */
    public SkeletonHost(@NonNull FrameLayout parent,
                        @LayoutRes int layoutRes,
                        @NonNull Context themeCtx) {
        if (layoutRes == 0) {
            throw new IllegalArgumentException("skeleton layoutRes must not be 0");
        }
        this.skeletonView = LayoutInflater.from(themeCtx).inflate(layoutRes, parent, false);
        collectShimmer(skeletonView);
        // 遮罩层吃掉触摸，避免下拉手势穿透到下层 SwipeRefreshLayout
        skeletonView.setClickable(true);
        skeletonView.setVisibility(View.GONE);
        parent.addView(skeletonView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // 兜底：即便自定义布局写了 auto_start=true，也先停掉；启动只由 show() 负责
        for (ShimmerFrameLayout s : shimmers) {
            s.stopShimmer();
        }
    }

    private void collectShimmer(@NonNull View v) {
        if (v instanceof ShimmerFrameLayout) {
            shimmers.add((ShimmerFrameLayout) v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectShimmer(g.getChildAt(i));
            }
        }
    }

    public void show() {
        if (showing) return;
        showing = true;
        skeletonView.setVisibility(View.VISIBLE);
        for (ShimmerFrameLayout s : shimmers) {
            s.startShimmer();
        }
    }

    public void hide() {
        if (!showing) return;
        showing = false;
        skeletonView.setVisibility(View.GONE);
        for (ShimmerFrameLayout s : shimmers) {
            s.stopShimmer();
        }
    }

    /** release() 调用：停动画、释放对 shimmer 容器的引用 */
    public void destroy() {
        hide();
        shimmers.clear();
    }

    public boolean isShowing() {
        return showing;
    }

    @NonNull
    public View getView() {
        return skeletonView;
    }
}

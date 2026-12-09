package com.example.staterecyclerview;

import android.content.Context;
import android.content.res.Resources;
import android.view.ContextThemeWrapper;

import androidx.annotation.NonNull;

/**
 * 库默认布局专用的主题 Context：只补齐、不覆盖。
 * <p>
 * {@link ContextThemeWrapper} 默认用 {@code theme.applyStyle(resId, true)}，
 * 会强行覆盖宿主主题里已定义的颜色角色（宿主自定义 colorSurface / colorPrimary
 * 会被 M3 默认值顶掉）。这里改成 force=false：宿主已有的值原样保留，
 * 宿主缺失的 M3 属性才由 {@code Theme.StateRecyclerView} 补上。
 * <p>
 * 这样既能根治「宿主是 M2 / 未定义 colorOnSurfaceVariant 时 inflate 崩」，
 * 又不会破坏宿主自己的配色。
 * <p>
 * LayoutInflater.from(this) 内部走 cloneInContext，会保留 AppCompat 的 Factory2，
 * 因此 AppCompatImageView / AppCompatButton 等仍按原路径创建。
 */
final class SrvThemeContext extends ContextThemeWrapper {

    SrvThemeContext(@NonNull Context base) {
        super(base, R.style.Theme_StateRecyclerView);
    }

    @Override
    protected void onApplyThemeResource(@NonNull Resources.Theme theme, int resId, boolean first) {
        // false = 只应用宿主尚未定义的属性
        theme.applyStyle(resId, false);
    }
}

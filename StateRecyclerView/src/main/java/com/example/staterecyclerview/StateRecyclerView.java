/*
 * ============================================================
 *  StateRecyclerView  定稿版
 * ------------------------------------------------------------
 *  状态：LOADING / CONTENT / EMPTY / ERROR，由 ListStateMachine 唯一持有
 *  驱动：只走 bind(LiveData<Resource<T>>)；已无手动状态 API
 *  加载视觉：骨架(受控扫光) 或 保留内容 + ClassicsHeader 文字刷新头，两级
 *  刷新头样式：默认跟随主题（layout_srv_header.xml 的 ?attr/），
 *              业务可用 3 个 srv_header* 属性或 getClassicsHeader() 覆盖
 *  刷新开关：refreshEnabled（XML srv_enableRefresh / setRefreshEnabled）独立管理，
 *            renderState 只改 4 层可见性，不碰刷新开关
 *  生命周期：init → bind / bindRefresh → release；实例不复用
 *
 *  依赖：SmartRefreshLayout kernel + refresh-header-classics 2.1.0、recyclerview、
 *        lifecycle-livedata、material(M3)、com.facebook.shimmer:shimmer:0.5.0
 *  主题：宿主主题不强制 M3；库默认页由 SrvThemeContext 只补缺失的 M3 属性
 *  上拉加载：XML + 代码双保险禁用，本控件不做分页
 * ============================================================
 */
package com.example.staterecyclerview;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.DrawableRes;
import androidx.annotation.IdRes;
import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.scwang.smart.refresh.header.ClassicsHeader;
import com.scwang.smart.refresh.layout.SmartRefreshLayout;

import java.util.List;

public class StateRecyclerView extends FrameLayout {

    /* ===================== 字段 ===================== */

    @Nullable private SmartRefreshLayout refreshLayout;
    @Nullable private RecyclerView recyclerView;
    @Nullable private ClassicsHeader refreshHeader;
    @Nullable private SkeletonHost skeletonHost;
    @Nullable private StatePageHost pageHost;

    @NonNull private final ListStateMachine stateMachine = new ListStateMachine();

    @LayoutRes private int skeletonLayoutRes = R.layout.layout_srv_skeleton;
    @Nullable private View customEmpty;
    @Nullable private View customError;

    private boolean inited = false;
    private boolean released = false;
    private int spanCount = 1;
    private boolean refreshEnabled = true;

    /** 刷新头样式覆盖；null / 0 表示「不覆盖，沿用 layout_srv_header.xml 的主题默认值」 */
    @Nullable private Integer headerBackgroundColor;
    @Nullable private Integer headerAccentColor;
    @DrawableRes private int headerArrowRes = 0;

    /**
     * 库自带默认布局（空/错/骨架 / 刷新头）的 inflate Context。
     * 只补齐宿主主题缺失的 M3 属性，不覆盖宿主已有配色；详见 SrvThemeContext。
     */
    @NonNull private final Context srvThemeCtx;

    /** 只摘本控件自己挂的那条 Observer，不影响同 owner 下其他观察者 */
    @Nullable private Runnable unbindAction;

    /* ===================== 构造 ===================== */

    public StateRecyclerView(@NonNull Context context) {
        this(context, null);
    }

    public StateRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public StateRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        this.srvThemeCtx = new SrvThemeContext(context);
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(
                    attrs, R.styleable.StateRecyclerView, defStyle, 0);
            this.spanCount = Math.max(1, a.getInt(R.styleable.StateRecyclerView_srv_spanCount, 1));
            this.refreshEnabled = a.getBoolean(R.styleable.StateRecyclerView_srv_enableRefresh, true);

            // 只在「业务真的写了这个属性」时记录覆盖值；用 Integer 区分
            // 「没写」与「写了 #00000000 透明色」。
            if (a.hasValue(R.styleable.StateRecyclerView_srv_headerBackgroundColor)) {
                this.headerBackgroundColor = a.getColor(
                        R.styleable.StateRecyclerView_srv_headerBackgroundColor, 0);
            }
            if (a.hasValue(R.styleable.StateRecyclerView_srv_headerAccentColor)) {
                this.headerAccentColor = a.getColor(
                        R.styleable.StateRecyclerView_srv_headerAccentColor, 0);
            }
            this.headerArrowRes = a.getResourceId(
                    R.styleable.StateRecyclerView_srv_headerArrowDrawable, 0);
            a.recycle();
        }
    }

    /* ===================== 初始化 ===================== */

    /** 幂等保护：二次调用 / release 后复用都抛异常 */
    public void init() {
        if (inited) {
            throw new IllegalStateException(released
                    ? "StateRecyclerView 已 release，不能复用，请新建实例"
                    : "StateRecyclerView 已经初始化过了");
        }
        inited = true;

        // 内容布局（SmartRefreshLayout + RecyclerView）无 ?attr 引用，保持宿主 Context；
        // 空/错/骨架三层才需要 srvThemeCtx 兜底 M3 属性。
        LayoutInflater.from(getContext()).inflate(R.layout.layout_srv_content, this, true);
        refreshLayout = findView(R.id.srv_refresh);
        recyclerView = findView(R.id.srv_rv);
        if (refreshLayout == null || recyclerView == null) {
            removeAllViews();
            inited = false;
            throw new IllegalStateException(
                    "StateRecyclerView 初始化失败：未找到 R.id.srv_refresh 或 R.id.srv_rv，请检查 layout_srv_content.xml");
        }

        recyclerView.setLayoutManager(
                new GridLayoutManager(getContext(), spanCount, RecyclerView.VERTICAL, false));
        recyclerView.setItemAnimator(null);

        // 文字提示头：下拉可以刷新 / 释放立即刷新 / 正在刷新 / 刷新完成。
        // 改成 inflate 独立布局，是为了让 srlPrimaryColor / srlAccentColor 能写 ?attr/；
        // 在 srvThemeCtx 下解析 → 默认自动跟随宿主主题配色，业务不用写一行 Java。
        // 时序：setRefreshHeader 必须早于 setOnRefreshListener（后者在 bindRefresh 里注册）。
        refreshHeader = (ClassicsHeader) LayoutInflater.from(srvThemeCtx)
                .inflate(R.layout.layout_srv_header, refreshLayout, false);

        // setAccentColor 内部把「上次更新」小字强制成 60% 不透明，深色底上会发灰；
        // 统一隐藏这一行，刷新头只保留四段状态文字。
        refreshHeader.setEnableLastTime(false);

        // 业务 XML 属性优先级高于主题默认值；没写则保留 layout_srv_header.xml 的结果。
        if (headerBackgroundColor != null) refreshHeader.setPrimaryColor(headerBackgroundColor);
        if (headerAccentColor != null) refreshHeader.setAccentColor(headerAccentColor);
        if (headerArrowRes != 0) refreshHeader.setArrowResource(headerArrowRes);

        refreshLayout.setRefreshHeader(refreshHeader);
        refreshLayout.setEnableLoadMore(false);   // 与 XML 的 srlEnableLoadMore 双保险
        refreshLayout.setEnableRefresh(refreshEnabled);

        // 库默认页含 ?attr/colorSurface、?attr/colorOnSurfaceVariant、?attr/colorError、
        // ?attr/materialButtonOutlinedStyle；必须在一个确定含这些属性的 Context 下 inflate。
        // srvThemeCtx 只补宿主缺失的 M3 属性，宿主自定义的配色保持不变。
        View empty = customEmpty != null
                ? customEmpty
                : LayoutInflater.from(srvThemeCtx).inflate(R.layout.layout_srv_empty, this, false);
        View error = customError != null
                ? customError
                : LayoutInflater.from(srvThemeCtx).inflate(R.layout.layout_srv_error, this, false);

        pageHost = new StatePageHost(this, empty, error);
        skeletonHost = new SkeletonHost(this, skeletonLayoutRes, srvThemeCtx);

        stateMachine.setOnStateChangeListener((next, old) -> renderState(next));
        renderState(stateMachine.getCurrent());
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private <V extends View> V findView(@IdRes int id) {
        return (V) findViewById(id);
    }

    /* ===================== 自定义入口（仅 init 前） ===================== */

    @NonNull public StateRecyclerView setSkeleton(@LayoutRes int layoutRes) {
        checkNotInited();
        this.skeletonLayoutRes = layoutRes;
        return this;
    }

    @NonNull public StateRecyclerView setEmptyView(@NonNull View v) {
        checkNotInited();
        this.customEmpty = v;
        return this;
    }

    @NonNull public StateRecyclerView setErrorView(@NonNull View v) {
        checkNotInited();
        this.customError = v;
        return this;
    }

    @NonNull public StateRecyclerView setEmptyLayout(@LayoutRes int layoutRes) {
        checkNotInited();
        this.customEmpty = LayoutInflater.from(srvThemeCtx).inflate(layoutRes, this, false);
        return this;
    }

    @NonNull public StateRecyclerView setErrorLayout(@LayoutRes int layoutRes) {
        checkNotInited();
        this.customError = LayoutInflater.from(srvThemeCtx).inflate(layoutRes, this, false);
        return this;
    }

    private void checkNotInited() {
        if (inited) {
            throw new IllegalStateException("init() 之后不能再设置自定义视图");
        }
    }

    /* ===================== 列数控制 ===================== */

    @NonNull public StateRecyclerView setSpanCount(int span) {
        if (inited) {
            throw new IllegalStateException("setSpanCount 必须在 init() 前调用");
        }
        this.spanCount = Math.max(1, span);
        return this;
    }

    /** 运行时改列：优先复用 LM，像素级滚动位置由 GridLayoutManager 自行保留 */
    public void updateSpanCount(int span) {
        checkInited();
        this.spanCount = Math.max(1, span);
        if (recyclerView == null) return;

        RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
        if (lm instanceof GridLayoutManager) {
            ((GridLayoutManager) lm).setSpanCount(this.spanCount);
            return;
        }

        // 业务替换过 LM 的兜底：重建并恢复首个可见位置（item 级对齐）
        int firstPos = 0;
        if (lm instanceof LinearLayoutManager) {
            firstPos = ((LinearLayoutManager) lm).findFirstVisibleItemPosition();
        }
        if (firstPos < 0) firstPos = 0;
        recyclerView.setLayoutManager(
                new GridLayoutManager(getContext(), this.spanCount, RecyclerView.VERTICAL, false));
        recyclerView.setItemAnimator(null);
        final int targetPos = firstPos;
        recyclerView.post(() -> recyclerView.scrollToPosition(targetPos));
    }

    public int getSpanCount() { return spanCount; }

    /* ===================== 基础 API ===================== */

    @NonNull public RecyclerView getRecyclerView() {
        checkInited();
        if (recyclerView == null) throw new IllegalStateException("recyclerView 为空");
        return recyclerView;
    }

    @NonNull public SmartRefreshLayout getRefreshLayout() {
        checkInited();
        if (refreshLayout == null) throw new IllegalStateException("refreshLayout 为空");
        return refreshLayout;
    }

    /**
     * 运行时改刷新头样式用。控件自己创建的实例，类型是确定的，业务不需要
     * getRefreshLayout().getRefreshHeader() 再强转。
     * 例：setPrimaryColor(背景) / setAccentColor(文字+箭头+进度圈) /
     *     setArrowResource(箭头图案) / setEnableLastTime(上次更新小字)。
     */
    @NonNull public ClassicsHeader getClassicsHeader() {
        checkInited();
        if (refreshHeader == null) throw new IllegalStateException("refreshHeader 为空");
        return refreshHeader;
    }

    @NonNull public StatePageHost getPageHost() {
        checkInited();
        if (pageHost == null) throw new IllegalStateException("pageHost 为空");
        return pageHost;
    }

    @NonNull public SkeletonHost getSkeletonHost() {
        checkInited();
        if (skeletonHost == null) throw new IllegalStateException("skeletonHost 为空");
        return skeletonHost;
    }

    public void setAdapter(@NonNull RecyclerView.Adapter<?> adapter) {
        checkInited();
        if (recyclerView == null) throw new IllegalStateException("recyclerView 为空");
        recyclerView.setAdapter(adapter);
    }

    @NonNull public ViewState getCurrentState() {
        checkInited();
        return stateMachine.getCurrent();
    }

    /* ===================== 回调 ===================== */

    public interface OnDataCallback<T> {
        void onData(T data);
    }

    /* ===================== bind（唯一驱动入口） ===================== */

    public <T> void bind(@NonNull RecyclerView.Adapter<?> adapter,
                         @NonNull LiveData<Resource<T>> source,
                         @NonNull LifecycleOwner owner,
                         @NonNull Mapper<T, Boolean> isEmpty,
                         @NonNull FirstLoadStrategy strategy,
                         @Nullable OnDataCallback<T> onData) {
        checkInited();
        setAdapter(adapter);

        // 重绑：只移除本控件上一次挂的观察者
        if (unbindAction != null) {
            unbindAction.run();
            unbindAction = null;
        }

        Observer<Resource<T>> observer = res -> {
            if (res.isLoading()) {
                boolean skeleton = resolveSkeleton(res, strategy);
                stateMachine.beginLoad(skeleton);
                if (skeleton) {
                    stopRefreshing();
                } else if (refreshEnabled && refreshLayout != null && !refreshLayout.isRefreshing()) {
                    // 代码触发刷新（onResume 自动刷、静默重拉）时主动显示文字头。
                    // autoRefreshAnimationOnly 只出动画、不触发 OnRefreshListener，
                    // 所以不会重复跑一遍业务加载；用户手势下拉时框架已在 Refreshing，
                    // isRefreshing() 为 true 会跳过这里，两个入口不会打架。
                    refreshLayout.autoRefreshAnimationOnly();
                }
            } else if (res.isSuccess()) {
                T data = res.data;
                if (onData != null) onData.onData(data);
                boolean empty = data == null || Boolean.TRUE.equals(isEmpty.apply(data));
                stateMachine.submitData(empty);
                stopRefreshing();
            } else if (res.isError()) {
                stateMachine.submitError();
                stopRefreshing();
            }
        };
        source.observe(owner, observer);
        unbindAction = () -> source.removeObserver(observer);
    }

    public <T> void bind(@NonNull RecyclerView.Adapter<?> adapter,
                         @NonNull LiveData<Resource<T>> source,
                         @NonNull LifecycleOwner owner,
                         @NonNull Mapper<T, Boolean> isEmpty,
                         @NonNull FirstLoadStrategy strategy) {
        bind(adapter, source, owner, isEmpty, strategy, null);
    }

    public <T> void bind(@NonNull RecyclerView.Adapter<?> adapter,
                         @NonNull LiveData<Resource<T>> source,
                         @NonNull LifecycleOwner owner,
                         @NonNull Mapper<T, Boolean> isEmpty) {
        bind(adapter, source, owner, isEmpty, FirstLoadStrategy.getDefault(), null);
    }

    public <T extends List<?>> void bind(@NonNull RecyclerView.Adapter<?> adapter,
                                         @NonNull LiveData<Resource<T>> source,
                                         @NonNull LifecycleOwner owner) {
        bind(adapter, source, owner, c -> c == null || c.isEmpty(), FirstLoadStrategy.getDefault(), null);
    }

    /** AUTO：尊重数据层意图，且"没有任何内容可保留"时兜底出骨架 */
    private boolean resolveSkeleton(@NonNull Resource<?> res, @NonNull FirstLoadStrategy strategy) {
        switch (strategy) {
            case ALWAYS: return true;
            case NEVER:  return false;
            case AUTO:
            default:     return res.isSkeleton() || !stateMachine.hasLoadedContent();
        }
    }

    /** 终态收起刷新头；未处于刷新状态时 SmartRefreshLayout 内部会自行忽略，安全 */
    private void stopRefreshing() {
        if (refreshLayout != null) refreshLayout.finishRefresh();
    }

    /* ===================== 交互与刷新开关 ===================== */

    public void setOnEmptyAction(@NonNull Runnable r) {
        checkInited();
        if (pageHost == null) throw new IllegalStateException("pageHost 为空");
        pageHost.setEmptyAction(r);
    }

    public void setOnErrorAction(@NonNull Runnable r) {
        checkInited();
        if (pageHost == null) throw new IllegalStateException("pageHost 为空");
        pageHost.setErrorAction(r);
    }

    /** 只注册回调；是否可用由 srv_enableRefresh / setRefreshEnabled 决定 */
    public void bindRefresh(@NonNull Runnable r) {
        checkInited();
        if (refreshLayout == null) throw new IllegalStateException("refreshLayout 为空");
        // SmartRefreshLayout.OnRefreshListener#onRefresh(RefreshLayout) 是单参数接口，
        // 不能写成无参 lambda，否则编译不过。
        refreshLayout.setOnRefreshListener(refresh -> r.run());
    }

    /** init 前后均可调用；init 前只改配置，init 时应用；init 后立即生效 */
    public void setRefreshEnabled(boolean enabled) {
        if (released) {
            throw new IllegalStateException("StateRecyclerView 已 release，不能复用，请新建实例");
        }
        this.refreshEnabled = enabled;
        if (refreshLayout != null) {
            if (!enabled) refreshLayout.finishRefresh();  // 关开关前先收起正在显示的头
            refreshLayout.setEnableRefresh(enabled);
        }
    }

    /* ===================== 渲染（只管可见性） ===================== */

    private void renderState(@NonNull ViewState state) {
        if (skeletonHost == null || recyclerView == null || pageHost == null) {
            return;
        }
        switch (state) {
            case LOADING:
                if (stateMachine.isSkeletonLoading()) {
                    skeletonHost.show();
                    recyclerView.setVisibility(View.GONE);
                } else {
                    skeletonHost.hide();
                    recyclerView.setVisibility(View.VISIBLE);
                }
                pageHost.apply(ViewState.CONTENT);
                break;
            case CONTENT:
                skeletonHost.hide();
                recyclerView.setVisibility(View.VISIBLE);
                pageHost.apply(ViewState.CONTENT);
                break;
            case EMPTY:
                skeletonHost.hide();
                recyclerView.setVisibility(View.GONE);
                pageHost.apply(ViewState.EMPTY);
                break;
            case ERROR:
                skeletonHost.hide();
                recyclerView.setVisibility(View.GONE);
                pageHost.apply(ViewState.ERROR);
                break;
        }
    }

    /* ===================== 生命周期 ===================== */

    /** Fragment.onDestroyView / Activity.onDestroy 中调用；调用后实例不可复用 */
    public void release() {
        if (!inited || released) return;
        released = true;

        if (unbindAction != null) {
            unbindAction.run();
            unbindAction = null;
        }
        stateMachine.setOnStateChangeListener((n, o) -> {});
        if (skeletonHost != null) skeletonHost.destroy();
        if (pageHost != null) pageHost.release();
        if (recyclerView != null) recyclerView.setAdapter(null);
        if (refreshLayout != null) {
            refreshLayout.setOnRefreshListener(null);
            refreshLayout.finishRefresh();
            refreshLayout.setEnableRefresh(false);
        }
        refreshHeader = null;
    }

    private void checkInited() {
        if (!inited) {
            throw new IllegalStateException("必须先调用 init() 才能使用 StateRecyclerView");
        }
        if (released) {
            throw new IllegalStateException("StateRecyclerView 已 release，不能复用，请新建实例");
        }
    }
}

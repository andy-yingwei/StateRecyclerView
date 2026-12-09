/*
 * ============================================================
 *  StateRecyclerView 测试台（配合「改造包」使用）
 * ------------------------------------------------------------
 *  放同一个包 com.example.staterecyclerview，R 直接可见。
 *  覆盖验证：
 *   1. 骨架扫光受控启停 / 两级加载提示
 *   2. 空错页按钮重试、AUTO 兜底
 *   3. 下拉手势刷新 与 代码触发刷新
 *   4. srv_enableRefresh 与 setRefreshEnabled
 *   5. 三个 FirstLoadStrategy（重绑）
 *   6. 重绑不清掉同 owner 下的其他观察者（statusObserver 专门盯这个）
 *   7. updateSpanCount 保留滚动位置
 *   8. LiveData 粘性重放（旋转屏幕）、release 生命周期
 *   9. 刷新头默认跟随主题 + getClassicsHeader() 运行时改配色/箭头
 *  没有引人任何新依赖去模拟网络：Handler + MutableLiveData，延迟 1 秒。
 * ============================================================
 */
package com.example.mystaterecyclerview;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.example.staterecyclerview.FirstLoadStrategy;
import com.example.staterecyclerview.Resource;
import com.example.staterecyclerview.StateRecyclerView;
import com.scwang.smart.refresh.header.ClassicsHeader;

import java.util.ArrayList;
import java.util.List;

public class StateRecyclerViewTestActivity extends AppCompatActivity {

    private StateRecyclerView list;
    private TestViewModel vm;
    private TestAdapter adapter;
    private TextView tvStatus;

    private FirstLoadStrategy strategy = FirstLoadStrategy.getDefault();
    private int span = 1;
    private boolean refreshEnabled = true;
    /** statusObserver 收到回调的次数；用于验证重绑不会清掉别人的观察者 */
    private int statusHits = 0;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_state_recycler_test);

        list = findViewById(R.id.srv_test_view);
        tvStatus = findViewById(R.id.tv_status);

        vm = new ViewModelProvider(this).get(TestViewModel.class);
        adapter = new TestAdapter();

        // 契约 1：init 一次
        list.init();

        // 契约 2：唯一驱动入口
        rebind();

        // 契约 3：下拉手势 → 非骨架刷新
        list.bindRefresh(() -> vm.load(false, TestViewModel.Mode.SUCCESS));

        // 契约 4：空/错页按钮重试
        list.setOnEmptyAction(() -> vm.coldStart());
        list.setOnErrorAction(() -> vm.coldStart());

        // 常驻的「旁观察者」：同 owner、同 source。
        // 旧版 bind() 里 removeObservers(owner) 会把它清掉；改造版只摘自己那条，
        // 所以切换策略重绑后，下面的命中数必须继续增长。
        vm.state.observe(this, res -> {
            statusHits++;
            renderStatus(res);
        });

        wireButtons();

        // 首次加载；旋转重建时 ViewModel 已有值，靠 LiveData 粘性重放直接恢复内容
        if (vm.state.getValue() == null) {
            vm.coldStart();
        }
        renderStatus(vm.state.getValue());
    }

    private void rebind() {
        list.bind(adapter,
                  vm.state,
                  this,
                  items -> items == null || items.isEmpty(),
                  strategy,
                  items -> adapter.submitList(items));
    }

    private void wireButtons() {
        click(R.id.btn_cold, v -> vm.coldStart());
        click(R.id.btn_refresh, v -> vm.load(false, TestViewModel.Mode.SUCCESS));
        click(R.id.btn_empty, v -> vm.load(false, TestViewModel.Mode.EMPTY));
        click(R.id.btn_error, v -> vm.load(false, TestViewModel.Mode.ERROR));

        Button btnSpan = findViewById(R.id.btn_span);
        btnSpan.setOnClickListener(v -> {
            span = (span == 1) ? 2 : 1;
            list.updateSpanCount(span);
            btnSpan.setText(spanLabel());
            renderStatus(vm.state.getValue());
        });

        Button btnToggle = findViewById(R.id.btn_toggle_refresh);
        btnToggle.setOnClickListener(v -> {
            refreshEnabled = !refreshEnabled;
            list.setRefreshEnabled(refreshEnabled);
            btnToggle.setText(refreshEnabled ? "刷新开关 开" : "刷新开关 关");
            renderStatus(vm.state.getValue());
        });

        Button btnStrategy = findViewById(R.id.btn_strategy);
        btnStrategy.setOnClickListener(v -> {
            strategy = next(strategy);
            btnStrategy.setText("策略 " + strategy.name());
            rebind();          // strategy 是 bind 的参数，切换必须重绑
            vm.coldStart();    // 立刻观察该策略下的 LOADING 视觉
        });

        click(R.id.btn_read_state, v -> Toast.makeText(this,
                "控件状态: " + list.getCurrentState()
                        + " | 骨架显示中: " + list.getSkeletonHost().isShowing()
                        + " | itemCount: " + adapter.getItemCount(),
                Toast.LENGTH_SHORT).show());

        // 验证 getClassicsHeader() 运行时覆盖：背景、文字/箭头颜色、箭头图案。
        // 不提供「恢复」按钮——重进页面即回到主题默认，正好顺带验证默认值生效。
        click(R.id.btn_header_style, v -> {
            ClassicsHeader h = list.getClassicsHeader();
            h.setPrimaryColor(0xFFE8DEF8);       // 背景（@ColorInt，不是 R.color id）
            h.setAccentColor(0xFF21005D);        // 文字 + 箭头 + 进度圈，一个 API 全覆盖
            h.setArrowResource(R.drawable.ic_test_header_arrow);
            Toast.makeText(this, "刷新头已覆盖：下拉看效果，重进页面恢复主题默认",
                    Toast.LENGTH_SHORT).show();
        });
    }

    private void click(int id, View.OnClickListener l) {
        View v = findViewById(id);
        v.setOnClickListener(l);
    }

    private String spanLabel() {
        return "列数 " + span;
    }

    private FirstLoadStrategy next(@NonNull FirstLoadStrategy s) {
        switch (s) {
            case AUTO:   return FirstLoadStrategy.ALWAYS;
            case ALWAYS: return FirstLoadStrategy.NEVER;
            case NEVER:
            default:     return FirstLoadStrategy.AUTO;
        }
    }

    private void renderStatus(@Nullable Resource<List<String>> res) {
        String live = res == null
                ? "null"
                : res.status.name() + (res.isLoading() ? " / skeleton=" + res.isSkeleton() : "");
        tvStatus.setText("LiveData: " + live
                + "  |  策略: " + strategy.name()
                + "  |  列数: " + list.getSpanCount()
                + "\n刷新开关: " + (refreshEnabled ? "开" : "关")
                + "  |  旁观察者命中: " + statusHits
                + "（切策略重绑后此数应继续增长）");
    }

    @Override
    protected void onDestroy() {
        // 契约 5：必须调用；之后该实例不可复用
        list.release();
        super.onDestroy();
    }

    /* ===================== 测试用 ViewModel ===================== */

    public static class TestViewModel extends ViewModel {

        public enum Mode { SUCCESS, EMPTY, ERROR }

        final MutableLiveData<Resource<List<String>>> state = new MutableLiveData<>();

        private final Handler handler = new Handler(Looper.getMainLooper());
        private int round = 0;

        /** 冷启动 / 整页重载：明确要求骨架 */
        void coldStart() {
            load(true, Mode.SUCCESS);
        }

        /**
         * @param skeleton 本次 LOADING 的意图；AUTO 会尊重它，
         *                 且"从未成功展示过内容"时仍会兜底出骨架
         */
        void load(boolean skeleton, @NonNull Mode mode) {
            handler.removeCallbacksAndMessages(null);
            state.setValue(Resource.<List<String>>loading(skeleton));

            final int r = ++round;
            handler.postDelayed(() -> {
                switch (mode) {
                    case EMPTY:
                        state.setValue(Resource.success(new ArrayList<String>()));
                        break;
                    case ERROR:
                        state.setValue(Resource.<List<String>>error());
                        break;
                    case SUCCESS:
                    default:
                        List<String> data = new ArrayList<>();
                        for (int i = 1; i <= 20; i++) {
                            data.add("第 " + r + " 轮 · 条目 " + i);
                        }
                        state.setValue(Resource.success(data));
                        break;
                }
            }, 1000);
        }

        @Override
        protected void onCleared() {
            handler.removeCallbacksAndMessages(null);
            super.onCleared();
        }
    }

    /* ===================== 测试用 Adapter ===================== */

    public static class TestAdapter extends RecyclerView.Adapter<TestAdapter.VH> {

        @NonNull private List<String> items = new ArrayList<>();

        void submitList(@Nullable List<String> data) {
            items = (data == null) ? new ArrayList<String>() : new ArrayList<>(data);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_test_row, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            holder.tv.setText(items.get(position));
        }

        @Override
        public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            final TextView tv;

            VH(@NonNull View itemView) {
                super(itemView);
                tv = itemView.findViewById(R.id.tv_row);
            }
        }
    }
}

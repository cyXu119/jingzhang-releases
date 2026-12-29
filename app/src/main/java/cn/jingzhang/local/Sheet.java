package cn.jingzhang.local;

import android.app.Dialog;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Objects;

/**
 * 账本操作面板。底部保留操作区，只让中间的明细或列表滚动。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class Sheet extends Dialog {
    /**
     * 选择文件、更新、核对等操作需要在面板展示后动态修改主按钮。
     */
    private TextView positive;
    /**
     * 单选和多选使用可回收行的系统列表。
     */
    private ListView choices;

    private Sheet(MainActivity host) {
        super(host, android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        Window window = Objects.requireNonNull(getWindow());
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.setDimAmount(0.34f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (host.ledger().options().privateMode()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        setCanceledOnTouchOutside(true);
    }

    TextView primaryAction() {
        return positive;
    }

    /**
     * 多选列表在勾选前不可提交，按钮显示本次选择的数量。
     */
    void selectedAction(String action, int count, String unit) {
        positive.setEnabled(count > 0);
        positive.setAlpha(count > 0 ? 1f : 0.48f);
        positive.setText(count == 0 ? action : action + "  ·  已选 " + count + " " + unit);
    }

    int selection() {
        return choices.getCheckedItemPosition();
    }

    /**
     * 面板本身不读写账目，取消只关闭当前窗口。
     */
    static final class Builder extends Ui {
        /**
         * 平板和平放横屏使用有限宽度，以免金额和说明相距过远。
         */
        private static final int MAX_WIDTH = 560;
        /**
         * 预留背景区域，便于识别当前操作所在页面。
         */
        private static final float HEIGHT_LIMIT = 0.91f;
        /**
         * 一个构建器只绑定一个窗口。
         */
        private final Sheet sheet;
        /**
         * 标题与关闭按钮在长列表上方保持可见。
         */
        private final TextView heading;
        /**
         * 文字、表单和普通内容共享一个滚动区。
         */
        private final LinearLayout body;
        /**
         * 选择操作与危险动作的确认按钮分开显示。
         */
        private final LinearLayout actions;

        Builder(MainActivity host) {
            super(host);
            sheet = new Sheet(host);
            heading = text("", 20, INK, true);
            body = column();
            actions = row();
        }

        Builder setTitle(String label) {
            heading.setText(label);
            sheet.setTitle(label);
            return this;
        }

        /**
         * 保留原说明的分段，分开排版。
         */
        Builder setMessage(String message) {
            String[] paragraphs = message.split("\n\n+");
            for (String part : paragraphs) {
                if (!part.isEmpty()) {
                    if (body.getChildCount() > 0) {
                        gap(body, 12);
                    }
                    TextView line = text(part, 14, SUB, false);
                    line.setLineSpacing(dp(5), 1);
                    add(body, line);
                }
            }
            return this;
        }

        /**
         * 已经带滚动容器的旧表单取出其内容，避免两个纵向滚动区争夺手势。
         */
        Builder setView(View view) {
            View child = view;
            if (view instanceof ScrollView scroll && scroll.getChildCount() == 1) {
                child = scroll.getChildAt(0);
                scroll.removeView(child);
                child.setPadding(0, 0, 0, 0);
            }
            if (child instanceof android.widget.EditText) {
                child.setBackground(surface(PAPER, 15));
                pad(child, 16, 14);
            }
            add(body, child);
            return this;
        }

        Builder setPositiveButton(String label, DialogInterface.OnClickListener listener) {
            TextView button = primary(label, () -> finish(BUTTON_POSITIVE, listener));
            button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{0x9AFFFFFF, WHITE}));
            sheet.positive = button;
            return this;
        }

        /**
         * 单纯的取消和关闭统一由右上角完成。带返回逻辑的次操作独立保留。
         */
        Builder setNegativeButton(String label, DialogInterface.OnClickListener listener) {
            alternate(label, BUTTON_NEGATIVE, listener);
            return this;
        }

        Builder setNeutralButton(String label, DialogInterface.OnClickListener listener) {
            alternate(label, BUTTON_NEUTRAL, listener);
            return this;
        }

        private void alternate(String label, int key, DialogInterface.OnClickListener listener) {
            TextView action = pill(label, GREEN, MINT, () -> finish(key, listener));
            action.setMinHeight(dp(50));
            if (actions.getChildCount() > 0) {
                gap(actions, 10);
            }
            fill(actions, action);
        }

        /**
         * 先收起当前窗口再打开下一步，避免叠层吞掉返回事件。
         */
        private void finish(int key, DialogInterface.OnClickListener listener) {
            sheet.dismiss();
            if (listener != null) {
                listener.onClick(sheet, key);
            }
        }

        /**
         * 自定义核对卡片与菜单共享固定操作区。
         */
        Builder setList(ListView items) {
            items.setVerticalScrollBarEnabled(false);
            sheet.choices = items;
            return this;
        }

        Builder setItems(String[] names, DialogInterface.OnClickListener listener) {
            ListView list = list(names, ListView.CHOICE_MODE_NONE);
            list.setOnItemClickListener((parent, view, position, id) -> finish(position, listener));
            return this;
        }

        Builder setSingleChoiceItems(String[] names, int index) {
            ListView list = list(names, ListView.CHOICE_MODE_SINGLE);
            if (index >= 0) {
                list.setItemChecked(index, true);
            }
            return this;
        }

        /**
         * 普通菜单保留箭头，选项用勾选标记和底色标出当前状态。
         */
        private ListView list(String[] names, int mode) {
            ListView list = new ListView(host);
            setList(list);
            list.setChoiceMode(mode);
            list.setDivider(new ColorDrawable(LINE));
            list.setDividerHeight(Math.max(1, dp(0.5f)));
            list.setAdapter(new ArrayAdapter<>(host, android.R.layout.simple_list_item_1, names) {
                @Override
                public View getView(int position, View recycled, ViewGroup parent) {
                    CheckedTextView label = recycled instanceof CheckedTextView old ? old : choice(mode);
                    label.setText(getItem(position));
                    return label;
                }
            });
            return list;
        }

        private CheckedTextView choice(int mode) {
            CheckedTextView label = new CheckedTextView(host);
            label.setTextSize(15);
            label.setTextColor(INK);
            label.setMinHeight(dp(54));
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setLineSpacing(dp(4), 1);
            pad(label, 10, 11);
            if (mode == ListView.CHOICE_MODE_NONE) {
                label.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.v_next, 0);
                label.setCompoundDrawableTintList(ColorStateList.valueOf(SUB));
            } else {
                label.setCheckMarkDrawable(new android.widget.RadioButton(host).getButtonDrawable());
                label.setCheckMarkTintList(ColorStateList.valueOf(GREEN));
                android.graphics.drawable.StateListDrawable surface = new android.graphics.drawable.StateListDrawable();
                surface.addState(new int[]{android.R.attr.state_checked}, surface(MINT, 14));
                label.setBackground(surface);
            }
            return label;
        }

        /**
         * 用当前可用高度约束面板，输入法出现时仍能滚到最后一个控件。
         */
        Sheet create() {
            int cap = dp(host.getResources().getConfiguration().screenHeightDp * HEIGHT_LIMIT);
            LinearLayout panel = new LinearLayout(host) {
                @Override
                protected void onMeasure(int width, int height) {
                    int available = MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED
                        ? cap : Math.min(cap, MeasureSpec.getSize(height));
                    super.onMeasure(width, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST));
                }
            };
            panel.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable background = surface(WHITE, 0);
            float radius = dp(26);
            background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
            panel.setBackground(background);
            int side = dp(host.getResources().getConfiguration().screenWidthDp < NARROW_WIDTH ? 16 : 20);
            panel.setPadding(side, dp(14), side, dp(18));
            LinearLayout top = row();
            fill(top, heading);
            gap(top, 8);
            top.addView(actionIcon(R.drawable.v_close, "关闭", SUB, PAPER, 44, sheet::cancel));
            add(panel, top);
            gap(panel, 10);
            View items = sheet.choices;
            if (items == null) {
                ScrollView scroll = new ScrollView(host);
                scroll.setVerticalScrollBarEnabled(false);
                scroll.addView(body);
                items = scroll;
            }
            panel.addView(items, new LinearLayout.LayoutParams(FILL, WRAP, 1f));
            if (sheet.positive != null) {
                if (actions.getChildCount() != 0) {
                    gap(actions, 10);
                }
                fill(actions, sheet.positive);
            }
            if (actions.getChildCount() > 0) {
                gap(panel, 14);
                add(panel, actions);
            }
            sheet.setContentView(panel);
            Window window = Objects.requireNonNull(sheet.getWindow());
            int width = Math.min(dp(MAX_WIDTH), dp(host.getResources().getConfiguration().screenWidthDp));
            window.setLayout(width, WRAP);
            return sheet;
        }

        Sheet show() {
            Sheet dialog = create();
            dialog.show();
            return dialog;
        }
    }
}

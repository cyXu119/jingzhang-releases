package cn.jingzhang.local;

import android.app.Dialog;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/**
 * 编辑真实账目或在确认前补充缺失信息。
 */
final class EntryEditor extends Ui {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA);

    /**
     * 每行快捷分类数。
     */
    private static final int COLUMNS = 5;

    private final Entry original;
    private final Entry draft;
    private final Dialog dialog;
    private final LinearLayout content;
    private final LinearLayout kinds;
    private LocalDateTime timestamp;
    private EditText amount;
    private EditText merchant;
    /**
     * 交易商品和个人备注各自独立。
     */
    private EditText product;
    /**
     * 用户填写的简短用途。
     */
    private EditText note;
    /**
     * 主动确认后才建立商户规则。
     */
    private CheckBox remember;
    /**
     * 在转账中单独标记或取消定投，不必等到同月重复扣款。
     */
    private CheckBox investment;
    /**
     * 显示分类是从何得出的。
     */
    private TextView basis;
    private EditText account;
    private EditText channel;
    private TextView category;
    private View categoryBox;
    private boolean categoryChosen;

    /**
     * 防止连续点击保存或移除。
     */
    private boolean saving;

    /**
     * 补记页选择的日期。
     */
    private TextView dateButton;

    /**
     * 补记页资金账户入口。
     */
    private TextView accountButton;

    /**
     * 短屏切换收支类型时，让商户入口与分类区域一起更新。
     */
    private Runnable refreshDetails;
    /**
     * 校验商户规则时能重新打开收起的选填字段。
     */
    private TextView detailsButton;

    EntryEditor(MainActivity host, Entry original) {
        super(host);
        this.original = original;
        draft = original == null ? new Entry() : original.copy();
        if (original == null) {
            draft.sources().add(Source.MANUAL);
        }
        timestamp = local(draft.getTime());
        dialog = new Dialog(host, android.R.style.Theme_Material_Light_NoActionBar);
        content = column();
        kinds = row();
    }

    void show() {
        Window window = Objects.requireNonNull(dialog.getWindow());
        window.setStatusBarColor(0xFFDAF4F8);
        window.setNavigationBarColor(PAPER);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (host.ledger().options().privateMode()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        LinearLayout root = column();
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            root.setForceDarkAllowed(false);
        }
        root.setBackground(new SoftLight());
        LinearLayout top = row();
        pad(top, 18, compactForm() ? 5 : 12);
        String label = original == null ? "记一笔" : "编辑账目";
        if (needsReview()) {
            label = "核对账目";
        }
        top.addView(actionIcon(R.drawable.v_prev, "返回", INK, WHITE, 42, dialog::dismiss));
        gap(top, 10);
        TextView title = single(label, 22, INK, true);
        fit(title, 14, 22);
        fill(top, title);
        if (original == null) {
            dateButton = pill(shortDate(), GREEN, WHITE, () -> pickDate(() -> dateButton.setText(shortDate())));
            int width = host.getResources().getConfiguration().screenWidthDp;
            pad(dateButton, 8, 6);
            fit(dateButton, 10, 13);
            top.addView(dateButton, dp(Math.min(114, width * 0.28f)), dp(42));
            gap(top, 6);
            TextView time = text(CLOCK.format(timestamp), 13, GREEN, true);
            time.setGravity(Gravity.CENTER);
            fit(time, 10, 13);
            top.addView(tap(time, WHITE, 20, () -> pickTime(() -> time.setText(CLOCK.format(timestamp)))),
                dp(60), dp(42));
        }
        add(root, top);
        ScrollView scroll = new ScrollView(host);
        pad(content, 17, 4);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(FILL, 0, 1f));
        if (original == null) {
            quick(root);
        } else {
            drawForm();
            add(root, editActions());
        }
        dialog.setContentView(root);
        dialog.show();
    }

    private LinearLayout editActions() {
        LinearLayout actions = row();
        pad(actions, 20, 14);
        if (original != null) {
            String discard = needsReview() ? "忽略此笔" : "移除";
            actions.addView(pill(discard, RED, 0xFFFFEFEA, this::discard));
            gap(actions, 12);
        }
        String save = needsReview() ? "单独确认入账" : "保存账目";
        fill(actions, primary(save, this::save));
        return actions;
    }

    /**
     * 小屏保留两行分类和完整键盘的操作空间。
     */
    private boolean compactForm() {
        return host.getResources().getConfiguration().screenHeightDp < 660;
    }

    /**
     * 补记页直接展示常用分类和金额键盘，支付信息与细分分类仍可展开修改。
     */
    private void quick(LinearLayout root) {
        kinds.setBackground(surface(0xDBE5EBFA, 23));
        pad(kinds, 4, 4);
        add(content, kinds);
        int spacing = compactForm() ? 9 : 12;
        gap(content, spacing);
        add(content, amountCard());
        gap(content, spacing);
        LinearLayout toggle = row();
        detailsButton = detailsShortcut(toggle);
        categoryBox = shortcuts();
        add(content, categoryBox);
        investment = fundChoice();
        add(content, investment);
        gap(content, 12);
        LinearLayout fields = card();
        merchant = inline(fields, "商户", "商户或对方名称", Facts.FIELD_LIMIT);
        if (detailsButton != null) {
            add(fields, remember);
        }
        rule(fields);
        note = inline(fields, "备注", "选填", Facts.FIELD_LIMIT);
        LinearLayout extra = column();
        rule(extra);
        product = inline(extra, "商品或服务", "选填", Facts.FIELD_LIMIT);
        rule(extra);
        account = inline(extra, "资金账户", "例如现金", 28);
        rule(extra);
        channel = inline(extra, "支付渠道", "选填", 24);
        LinearLayout fieldEnd = column();
        rule(fieldEnd);
        extra.setVisibility(View.GONE);
        account.setOnFocusChangeListener((v, active) -> {
            String current = account.getText().toString().trim();
            accountButton.setText(current.isEmpty() ? "选账户  ﹀" : current + "  ﹀");
        });
        add(fields, extra);
        add(fields, fieldEnd);
        toggle.setMinimumHeight(dp(46));
        toggle.setGravity(Gravity.CENTER);
        TextView more = text("商品与支付信息", 13, GREEN, true);
        toggle.addView(more);
        gap(toggle, 3);
        View arrow = glyph(R.drawable.v_down, GREEN, 17);
        toggle.addView(arrow);
        LinearLayout dock = column();
        LinearLayout keys = new EntryPad(host, amount).keyboard(this::save);
        LinearLayout actions = row();
        TextView total = pill("", GREEN, WHITE, toggle::performClick);
        total.setMinHeight(dp(50));
        fit(total, 10, 16);
        actions.addView(total, new LinearLayout.LayoutParams(0, WRAP, 1.6f));
        gap(actions, 10);
        fill(actions, primary("保存", this::save));
        actions.setVisibility(View.GONE);
        add(dock, keys);
        add(dock, actions);
        amount.setOnClickListener(view -> {
            if (extra.getVisibility() == View.VISIBLE) {
                toggle.performClick();
            } else {
                hideInput();
            }
        });
        refreshDetails = () -> showDetails(fields, extra, fieldEnd);
        add(fieldEnd, tap(toggle, 0, 12, () -> {
            hideInput();
            boolean expand = extra.getVisibility() != View.VISIBLE;
            extra.setVisibility(expand ? View.VISIBLE : View.GONE);
            refreshDetails.run();
            more.setText(expand ? "收起" : "商品与支付信息");
            arrow.setRotation(expand ? 180f : 0f);
            keys.setVisibility(expand ? View.GONE : View.VISIBLE);
            actions.setVisibility(expand ? View.VISIBLE : View.GONE);
            if (expand) {
                String value = amount.getText().toString();
                total.setText(String.format(Locale.CHINA, "¥ %s   ⌃", value.isEmpty() ? "0.00" : value));
                total.setContentDescription("修改金额，" + total.getText());
                fields.post(() -> fields.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, fields.getWidth(), fields.getHeight() + dp(12)), true));
            } else {
                content.post(() -> ((ScrollView) content.getParent()).scrollTo(0, 0));
            }
        }));
        add(content, fields);
        gap(content, 12);
        chooseKind(Entry.Kind.EXPENSE);
        int height = host.getResources().getConfiguration().screenHeightDp;
        if (height < FIXED_PAD_MIN_HEIGHT) {
            add(content, dock);
            gap(content, 12);
        } else {
            dock.setBackgroundColor(PAPER);
            pad(dock, 17, compactForm() ? 6 : 10);
            add(root, dock);
            watchKeyboard(root, dock, height);
        }
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    /**
     * 右侧固定保留账户入口，剩余宽度优先显示金额。
     */
    private LinearLayout amountCard() {
        LinearLayout price = card();
        pad(price, 16, compactForm() ? 5 : 11);
        LinearLayout line = row();
        line.addView(text("¥", 27, INK, true));
        gap(line, 5);
        amount = input("0.00", 13);
        amount.setContentDescription("金额（元）");
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setTextSize(32);
        amount.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        amount.setShowSoftInputOnFocus(false);
        amount.setCursorVisible(false);
        amount.setLongClickable(false);
        fill(line, amount);
        gap(line, 6);
        accountButton = pill("选账户  ﹀", GREEN, MINT, this::selectAccount);
        line.addView(accountButton);
        add(price, line);
        accountButton.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.42f));
        accountButton.setMaxLines(1);
        accountButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return price;
    }

    /**
     * 支出和退款可从快捷分类展开字段。收入和转账没有分类行，保留表单内的入口。
     */
    private void showDetails(View fields, View extra, View fieldEnd) {
        boolean folded = detailsButton != null && categoryBox.getVisibility() == View.VISIBLE;
        boolean expanded = extra.getVisibility() == View.VISIBLE;
        fields.setVisibility(folded && !expanded ? View.GONE : View.VISIBLE);
        fieldEnd.setVisibility(folded ? View.GONE : View.VISIBLE);
        if (detailsButton != null) {
            String name = merchant.getText().toString().trim();
            if (name.isEmpty()) {
                name = note.getText().toString().trim();
            }
            String label = name.isEmpty() ? "商户与备注" : name;
            detailsButton.setText(expanded ? "收起详情  ⌃" : label + "  ﹀");
            detailsButton.setContentDescription(expanded ? "收起详情" : "商户、备注、商品与支付信息");
        }
    }

    /**
     * 竖屏数字键盘固定在滚动区域下方。输入文字时用系统键盘替换，返回后恢复。
     */
    private void watchKeyboard(LinearLayout root, LinearLayout keys, int height) {
        android.graphics.Rect visible = new android.graphics.Rect();
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            root.getWindowVisibleDisplayFrame(visible);
            boolean writing = dp(height) - visible.height() > dp(100);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                android.view.WindowInsets insets = root.getRootWindowInsets();
                if (insets != null) {
                    writing = insets.isVisible(android.view.WindowInsets.Type.ime());
                }
            }
            int state = writing ? View.GONE : View.VISIBLE;
            if (keys.getVisibility() != state) {
                keys.setVisibility(state);
            }
        });
    }

    private void hideInput() {
        host.getSystemService(android.view.inputmethod.InputMethodManager.class)
            .hideSoftInputFromWindow(amount.getWindowToken(), 0);
        amount.requestFocus();
    }

    private CheckBox fundChoice() {
        CheckBox box = new CheckBox(host);
        box.setText("基金定投 · 统计本金，不计入消费");
        box.setTextColor(GREEN);
        box.setTextSize(14);
        box.setChecked(draft.investment());
        return box;
    }

    private EditText inline(LinearLayout parent, String caption, String hint, int limit) {
        LinearLayout item = row();
        item.addView(text(caption, 14, INK, true));
        gap(item, 10);
        EditText field = input(hint, limit);
        field.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        field.setContentDescription(caption);
        fill(item, field);
        add(parent, item);
        return field;
    }

    /**
     * 新账不默认推断为现金，列表仅含本机已经出现过的账户和常见选项。
     */
    private void selectAccount() {
        hideInput();
        java.util.Set<String> accounts = new java.util.LinkedHashSet<>();
        java.util.Collections.addAll(accounts, "未指定", "现金", "微信零钱", "支付宝余额", "余额宝");
        for (Entry row : host.ledger().entries()) {
            if (!row.getAccount().isEmpty() && row.getFunding() == null) {
                accounts.add(row.getAccount());
            }
        }
        String[] names = accounts.toArray(new String[0]);
        showPrivate(new Sheet.Builder(host).setTitle("资金账户")
            .setItems(names, (d, index) -> {
                account.setText(index == 0 ? "" : names[index]);
                accountButton.setText(index == 0 ? "选账户  ﹀" : names[index] + "  ﹀");
            }));
    }

    /**
     * 放不下完整的常用字段时，在分类下保留固定入口，避免金额键盘遮住半行商户名。
     */
    private TextView detailsShortcut(LinearLayout toggle) {
        android.content.res.Configuration screen = host.getResources().getConfiguration();
        int fullHeight = 820 + Math.round(Math.max(0, screen.fontScale - 1f) * 180);
        if (screen.screenHeightDp >= fullHeight || screen.screenHeightDp < FIXED_PAD_MIN_HEIGHT) {
            return null;
        }
        TextView button = single("商户与备注  ﹀", 13, GREEN, true);
        button.setMinHeight(dp(42));
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        return tap(button, 0, 12, toggle::performClick);
    }

    private LinearLayout shortcuts() {
        LinearLayout box = card();
        LinearLayout grid = column();
        add(box, grid);
        category = text("细分分类  ›", 13, GREEN, true);
        remember = new CheckBox(host);
        remember.setText("记住商户分类");
        remember.setTextColor(SUB);
        remember.setTextSize(12);
        LinearLayout detail = row();
        fill(detail, tap(category, 0, 12, () -> new CategoryDialogs(host).pick(path -> setPath(grid, path))));
        if (detailsButton == null) {
            detail.addView(remember);
            detail.setVisibility(View.GONE);
        } else {
            fit(category, 10, 13);
            gap(detail, 4);
            fill(detail, detailsButton);
        }
        category.setMinHeight(dp(detailsButton == null ? 36 : 42));
        category.setGravity(Gravity.CENTER_VERTICAL);
        add(box, detail);
        populate(grid);
        return box;
    }

    private void populate(LinearLayout grid) {
        grid.removeAllViews();
        String[] paths = {"餐饮", "购物", "交通", "居家", LedgerStats.COFFEE, "娱乐", "健康", "学习", "人情", ""};
        String[] names = {"餐饮", "购物", "出行", "居家", "咖啡", "娱乐", "医疗", "学习", "人情", "更多"};
        for (int i = 0; i < paths.length / COLUMNS; i++) {
            LinearLayout line = row();
            for (int j = 0; j < COLUMNS; j++) {
                int index = i * COLUMNS + j;
                String path = paths[index];
                boolean selected = categoryChosen && path.equals(Categories.path(draft));
                int color = selected ? WHITE : categoryColor(path);
                int icon = path.isEmpty() ? R.drawable.v_more : categoryIcon(path);
                if (LedgerStats.COFFEE.equals(path)) {
                    icon = R.drawable.v_coffee;
                }
                LinearLayout item = column();
                item.setGravity(Gravity.CENTER);
                pad(item, 0, compactForm() ? 3 : 5);
                int side = compactForm() ? 33 : 37;
                item.addView(picture(icon, color, selected ? GREEN : tint(color), side, 20), dp(side), dp(side));
                gap(item, 4);
                center(item, names[index], 13, selected ? GREEN : INK, selected);
                item.setSelected(selected);
                fill(line, tap(item, 0, 13, () -> {
                    if (path.isEmpty() || selected) {
                        new CategoryDialogs(host).pick(chosen -> setPath(grid, chosen));
                    } else {
                        setPath(grid, path);
                    }
                }));
            }
            add(grid, line);
        }
    }

    private void setPath(LinearLayout grid, String path) {
        categoryChosen = true;
        Categories.assign(draft, path, PurchaseDetails.USER);
        category.setText(String.format(Locale.CHINA, "%s  ›", Categories.label(draft)));
        ((View) category.getParent()).setVisibility(View.VISIBLE);
        remember.setVisibility(draft.getKind() == Entry.Kind.EXPENSE ? View.VISIBLE : View.GONE);
        populate(grid);
    }

    /**
     * 分开选择日期与时间，避免只改一天也要再确认一次时钟。
     */
    private void pickDate(Runnable refresh) {
        LedgerPeriod current = new LedgerPeriod(LedgerPeriod.Unit.DAY, timestamp.toLocalDate());
        new PeriodPicker(host, current, selected -> {
            timestamp = LocalDateTime.of(selected.anchor(), timestamp.toLocalTime());
            refresh.run();
        }).show(true, false);
    }

    private void pickTime(Runnable refresh) {
        LinearLayout clocks = row();
        clocks.setGravity(Gravity.CENTER);
        android.widget.NumberPicker hour = dial(23, timestamp.getHour());
        android.widget.NumberPicker minute = dial(59, timestamp.getMinute());
        clocks.addView(hour);
        clocks.addView(text("时", 15, SUB, true));
        gap(clocks, 20);
        clocks.addView(minute);
        clocks.addView(text("分", 15, SUB, true));
        new Sheet.Builder(host).setTitle("交易时间").setView(clocks)
            .setPositiveButton("确定", (item, which) -> {
                timestamp = timestamp.withHour(hour.getValue()).withMinute(minute.getValue()).withSecond(0).withNano(0);
                refresh.run();
            }).show();
    }

    /**
     * 使用 24 小时制，单个数字补零。
     */
    private android.widget.NumberPicker dial(int max, int value) {
        android.widget.NumberPicker picker = new android.widget.NumberPicker(host);
        picker.setMinValue(0);
        picker.setMaxValue(max);
        picker.setFormatter(number -> String.format(Locale.CHINA, "%02d", number));
        picker.setValue(value);
        picker.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        return picker;
    }

    private String shortDate() {
        int year = java.time.LocalDate.now(ZONE).getYear();
        if (timestamp.getYear() != year) {
            return timestamp.getYear() + "/" + timestamp.getMonthValue() + "/" + timestamp.getDayOfMonth();
        }
        return timestamp.getMonthValue() + "月" + timestamp.getDayOfMonth() + "日";
    }

    private boolean needsReview() {
        return original != null && original.pending() && !original.awaitingRate();
    }

    private void drawForm() {
        if (needsReview()) {
            TextView warn = text(original.getReview(), 14, AMBER, true);
            warn.setBackground(surface(SAND, 14));
            pad(warn, 14, 13);
            add(content, warn);
            gap(content, 11);
            mergePrompt();
        }
        kinds.setBackground(surface(0xDBE5EBFA, 23));
        pad(kinds, 4, 4);
        add(content, kinds);
        investment = fundChoice();
        add(content, investment);
        if (draft.getKind() == Entry.Kind.TRANSFER && WechatReceipt.SENT_TRANSFER.equals(draft.getMerchant())) {
            gap(content, 12);
            add(content, small("发出时待对方确认收款，不计入净支出。当前收款或退回状态请以微信为准。"));
        }
        if (draft.getFunding() != null) {
            new FundingReview(host).details(content, original, dialog::dismiss);
        } else if (!draft.separateParts().isEmpty()) {
            new FundingReview(host).reconsider(content, original, dialog::dismiss);
        }
        if (draft.getForeign() == null) {
            amount = field("金额（元）", "0.00", Money.input(draft.getCents()), 15);
        } else {
            foreignFields();
        }
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setTextSize(27);
        amount.setTextColor(GREEN);
        amount.setFocusable(draft.getFunding() == null);
        PurchaseDetails details = draft.details();
        if (details.original() != null && details.discount() > 0) {
            gap(content, 8);
            add(content, small("原价 " + yuan(details.original()) + "   ·   优惠 " + yuan(details.discount())
                + "   ·   仅统计实付"));
        }
        categoryBox = categoryRow();
        add(content, categoryBox);
        gap(content, 12);
        LinearLayout purpose = card();
        merchant = inline(purpose, "商户", "商户或对方", Facts.FIELD_LIMIT);
        merchant.setText(draft.getMerchant());
        rule(purpose);
        product = inline(purpose, "商品或服务", "选填", Facts.FIELD_LIMIT);
        product.setText(details.product());
        rule(purpose);
        note = inline(purpose, "个人备注", "选填", Facts.FIELD_LIMIT);
        note.setText(details.note());
        add(content, purpose);
        chooseKind(draft.getKind());
        gap(content, 12);
        LinearLayout payment = card();
        if (draft.getFunding() == null) {
            account = inline(payment, "资金账户", "银行卡仅填尾号", 28);
            account.setText(draft.getAccount());
            rule(payment);
        }
        channel = inline(payment, "支付渠道", "选填", 24);
        channel.setText(draft.getChannel());
        rule(payment);
        dates(payment);
        add(content, payment);
        if (!original.pending()) {
            relatedText();
        }
        gap(content, 12);
        sourceDetails(details);
        gap(content, 22);
    }

    private void foreignFields() {
        ForeignAmount originalAmount = draft.getForeign();
        LinearLayout details = column();
        pad(details, 14, 13);
        details.setBackground(surface(MINT, 14));
        gap(content, 14);
        add(content, details);
        String amountText = "原币金额   " + originalAmount.display();
        if (draft.estimated()) {
            amountText += "   ≈ " + yuan(draft.getCents());
        }
        add(details, text(amountText, 15, GREEN, true));
        if (draft.estimated()) {
            gap(details, 6);
            String price = originalAmount.rate().setScale(6, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
            add(details, small(originalAmount.date() + "  参考汇率   1 " + originalAmount.code() + " ≈ ¥ " + price));
            gap(details, 4);
            add(details, small("当前按估算计入收支，填写实际结算额后改用结算额。"));
        } else if (draft.awaitingRate()) {
            gap(details, 6);
            add(details, small("已保留原币，待换算后计入收支。也可在下方填写实际结算额。"));
        }
        boolean optional = draft.estimated() || draft.awaitingRate();
        String hint = draft.estimated() ? "留空保留估算" : "留空等待换算";
        String title = optional ? "人民币结算金额（选填）" : "人民币结算金额（元）";
        amount = field(title, optional ? hint : "0.00", optional ? "" : Money.input(draft.getCents()), 15);
    }

    private EditText field(String name, String hint, String value, int max) {
        gap(content, 16);
        add(content, text(name, 13, SUB, true));
        gap(content, 7);
        EditText control = input(hint, max);
        control.setTextSize(16);
        control.setText(value);
        control.setContentDescription(name);
        control.setBackground(surface(WHITE, 14));
        control.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        pad(control, 14, 13);
        add(content, control);
        return control;
    }

    private void chooseKind(Entry.Kind chosen) {
        if (draft.getFunding() != null && chosen != Entry.Kind.EXPENSE) {
            host.message("请先取消组合支付，再修改类型");
            return;
        }
        draft.setKind(chosen);
        kinds.removeAllViews();
        Entry.Kind[] order = {Entry.Kind.EXPENSE, Entry.Kind.INCOME, Entry.Kind.REFUND, Entry.Kind.TRANSFER};
        for (Entry.Kind kind : order) {
            segment(kinds, kind.caption(), kind == chosen, () -> chooseKind(kind));
        }
        boolean useCategory = chosen == Entry.Kind.EXPENSE || chosen == Entry.Kind.REFUND;
        categoryBox.setVisibility(useCategory ? View.VISIBLE : View.GONE);
        if (refreshDetails != null) {
            refreshDetails.run();
        }
        investment.setVisibility(chosen == Entry.Kind.TRANSFER ? View.VISIBLE : View.GONE);
        boolean expense = chosen == Entry.Kind.EXPENSE;
        remember.setVisibility(expense && categoryChosen ? View.VISIBLE : View.GONE);
    }

    /**
     * 只展示有证据的交易细节。
     */
    private void sourceDetails(PurchaseDetails details) {
        LinearLayout box = card();
        LinearLayout data = column();
        pair(data, "记录来源", original.sourceNames());
        if (!original.getPlatform().isEmpty()) {
            pair(data, "下单平台", original.getPlatform());
        }
        boolean order = original.from(Source.Family.ORDER) && original.sources().size() > 1;
        if (order && original.expense() > 0) {
            add(data, small("订单和付款凭证已合并，实付只计一次。"));
        }
        evidence(data, "时间依据", original.timeBasis());
        evidence(data, "消费场景", details.scene());
        evidence(data, "商户来源", details.merchantSource());
        evidence(data, "订单关联", details.deliveryBasis());
        evidence(data, "商品来源", details.productSource());
        disclosure(box, "识别依据", data);
        add(content, box);
    }

    private void evidence(LinearLayout parent, String label, String value) {
        if (!value.isEmpty()) {
            rule(parent);
            pair(parent, label, value);
        }
    }

    /**
     * 分类和依据放在同一张卡里，用户选择后才出现记住商户的选项。
     */
    private LinearLayout categoryRow() {
        LinearLayout box = column();
        gap(box, 12);
        LinearLayout card = card();
        LinearLayout line = row();
        pad(line, 0, 10);
        LinearLayout label = column();
        add(label, text("分类", 14, INK, true));
        String reason = draft.details().basis();
        basis = small("依据 · " + reason);
        basis.setPadding(0, dp(4), 0, 0);
        if (draft.needsCategory() || reason.isEmpty()) {
            basis.setVisibility(View.GONE);
        }
        add(label, basis);
        fill(line, label);
        gap(line, 8);
        category = text(Categories.label(draft), 15, GREEN, true);
        category.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.48f));
        category.setGravity(Gravity.END);
        line.addView(category);
        gap(line, 3);
        line.addView(glyph(R.drawable.v_next, SUB, 16));
        line.setMinimumHeight(dp(48));
        add(card, tap(line, 0, 14, () -> new CategoryDialogs(host).pick(path -> {
            categoryChosen = true;
            Categories.assign(draft, path, PurchaseDetails.USER);
            category.setText(Categories.label(draft));
            basis.setVisibility(View.GONE);
            remember.setVisibility(draft.getKind() == Entry.Kind.EXPENSE ? View.VISIBLE : View.GONE);
        })));
        remember = new CheckBox(host);
        remember.setText("记住这个商户的分类");
        remember.setTextColor(GREEN);
        remember.setTextSize(14);
        add(card, remember);
        add(box, card);
        return box;
    }

    private void dates(LinearLayout payment) {
        LinearLayout pick = row();
        TextView day = single(DATE.format(timestamp), 14, GREEN, true);
        day.setGravity(Gravity.CENTER);
        day.setMinHeight(dp(48));
        fit(day, 10, 14);
        TextView time = text(CLOCK.format(timestamp), 14, GREEN, true);
        time.setGravity(Gravity.CENTER);
        time.setMinHeight(dp(48));
        pick.addView(text("交易时间", 14, INK, true));
        gap(pick, 8);
        fill(pick, tap(day, 0, 14, () -> pickDate(() -> day.setText(DATE.format(timestamp)))));
        gap(pick, 4);
        pick.addView(tap(time, 0, 14, () -> pickTime(() -> time.setText(CLOCK.format(timestamp)))));
        add(payment, pick);
    }

    private void mergePrompt() {
        if (original.getRelated().isEmpty()) {
            return;
        }
        for (Entry row : host.ledger().entries()) {
            if (!row.getId().equals(original.getRelated()) || !row.posted()) {
                continue;
            }
            boolean compatible = row.getKind() == original.getKind() || Book.investmentBill(row, original);
            if (Objects.equals(row.getCents(), original.getCents()) && compatible) {
                String target = title(row) + "  " + yuan(row.getCents()) + "  " + STAMP.format(local(row.getTime()));
                String outcome = row.investment() ? "合并为同一笔基金定投，不计入消费。" : "合并后只统计一次。";
                add(content, option(R.drawable.v_layers, "合并到已有账目", target, () -> new Sheet.Builder(host)
                    .setTitle("确定是同一笔？")
                    .setMessage(outcome + "\n" + target)

                    .setPositiveButton("合并", (d, i) -> {
                        host.ledger().resolve(original, row, host::message);
                        dialog.dismiss();
                    }).show()));
                break;
            }
        }
    }

    private void relatedText() {
        long refunded = 0;
        for (Entry other : host.ledger().entries()) {
            if (!other.posted()) {
                continue;
            }
            if (original.getKind() == Entry.Kind.REFUND && other.getId().equals(original.getRelated())) {
                gap(content, 9);
                add(content, small("原消费  ·  " + title(other) + "  " + yuan(other.getCents())));
            }
            if (other.getKind() == Entry.Kind.REFUND && other.getRelated().equals(original.getId())) {
                refunded += other.getCents();
            }
        }
        if (refunded > 0) {
            gap(content, 9);
            add(content, small("累计已退  " + yuan(refunded) + "     实际支出  " + yuan(original.getCents() - refunded)));
        }
    }

    private void save() {
        if (saving) {
            return;
        }
        String number = amount.getText().toString().trim();
        boolean optional = draft.estimated() || draft.awaitingRate();
        boolean keepOriginal = optional && number.isEmpty();
        Long cents = keepOriginal ? draft.getCents() : Money.parse(number);
        boolean invalid = cents == null || number.startsWith("-");
        if (!keepOriginal && invalid) {
            amount.setError("请输入正数，最多保留两位小数");
            amount.requestFocus();
            return;
        }
        if (!Facts.validYear(timestamp.getYear())) {
            host.message("请选择 2000 至 2100 年内的日期");
            return;
        }
        if (!validMemory()) {
            return;
        }
        draft.setCents(cents);
        if (!keepOriginal && draft.getForeign() != null) {
            draft.setForeign(draft.getForeign().settled());
        }
        draft.setTime(timestamp.atZone(ZONE).toInstant().toEpochMilli());
        saveDetails();
        if (account != null) {
            draft.setAccount(Facts.shortField(account.getText().toString()));
        }
        draft.setChannel(Facts.shortField(channel.getText().toString()));
        if (original != null && !keepLink()) {
            draft.setRelated("");
        }
        if (!draft.awaitingRate()) {
            draft.setReview("");
        }
        draft.protectEdits(original);
        boolean learn = remember.isChecked() && draft.getKind() == Entry.Kind.EXPENSE;
        saving = true;
        host.ledger().edit(original, draft.copy(), learn, message -> {
            saving = false;
            host.message(message);
            if (LedgerApp.SAVED.equals(message)) {
                if (original == null) {
                    host.reveal(timestamp.toLocalDate());
                }
                dialog.dismiss();
            }
        });
    }

    /**
     * 在修改金额和汇率之前确认商户可以建立规则。
     */
    private boolean validMemory() {
        String name = Facts.shortField(merchant.getText().toString());
        boolean learn = remember.isChecked() && draft.getKind() == Entry.Kind.EXPENSE;
        if (learn && Categories.merchantKey(name).isEmpty()) {
            if (!merchant.isShown() && detailsButton != null) {
                detailsButton.performClick();
            }
            merchant.setError("请填写具体商户，或取消勾选记住商户");
            merchant.requestFocus();
            return false;
        }
        return true;
    }

    /**
     * 用户修改事实后只重算自动分类，备注不参与推断。
     */
    private void saveDetails() {
        String name = Facts.shortField(merchant.getText().toString());
        PurchaseDetails details = draft.details();
        String goods = Facts.shortField(product.getText().toString());
        boolean newShop = !name.equals(draft.getMerchant());
        boolean newProduct = !goods.equals(details.product());
        if (newShop) {
            draft.setMerchant(name);
            details.setMerchantSource(PurchaseDetails.USER);
        }
        if (newProduct) {
            details.setProduct(goods, PurchaseDetails.USER);
        }
        details.setNote(Facts.tidy(note.getText().toString()));
        if (draft.getKind() == Entry.Kind.TRANSFER && investment.isChecked()) {
            details.investment();
        } else {
            details.clearInvestment();
        }
        details.prices(draft, details.original(), details.discount());
        boolean recalculate = original == null || newShop || newProduct || original.getKind() != draft.getKind();
        if (recalculate && !PurchaseDetails.USER.equals(details.basis())) {
            Categories.assign(draft, Facts.OTHER, "");
            host.ledger().rules().apply(draft);
        }
    }

    private boolean keepLink() {
        return !original.pending() && original.getKind() == draft.getKind()
            && Objects.equals(original.getCents(), draft.getCents());
    }

    private void discard() {
        if (saving) {
            return;
        }
        if (!original.getDebitId().isEmpty()) {
            host.message("请先在账目详情中分开银行扣款");
            return;
        }
        if (original.getFunding() != null && original.getFunding().linked()) {
            host.message("请先取消合并，再选择要移除的记录");
            return;
        }
        LinearLayout prompt = column();
        add(prompt, text(title(original), 15, INK, true));
        pair(prompt, original.getKind().caption(), amount(original));
        rule(prompt);
        pair(prompt, "交易时间", STAMP.format(local(original.getTime())));
        gap(prompt, 8);
        add(prompt, small("仅从静账移除，保留防重复识别码，不影响原支付平台账单。"));
        new Sheet.Builder(host)
            .setTitle("移除这笔记录？")
            .setView(prompt)

            .setPositiveButton("确认移除", (d, i) -> {
                host.ledger().resolve(original, null, host::message);
                dialog.dismiss();
            }).show();
    }
}

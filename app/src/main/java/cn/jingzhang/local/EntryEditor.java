package cn.jingzhang.local;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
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
     * 补记页选择的日期与时间。
     */
    private TextView dateButton;

    /**
     * 补记页资金账户入口。
     */
    private TextView accountButton;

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
        pad(top, 18, 12);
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
            dateButton = pill(shortDate(), GREEN, WHITE, this::quickDate);
            top.addView(dateButton);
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
     * 补记页直接展示常用分类和金额键盘，支付信息与细分分类仍可展开修改。
     */
    private void quick(LinearLayout root) {
        kinds.setBackground(surface(0xDBE5EBFA, 23));
        pad(kinds, 4, 4);
        add(content, kinds);
        gap(content, 12);
        LinearLayout price = card();
        pad(price, 17, 11);
        LinearLayout heading = row();
        fill(heading, text("金额（元）", 14, SUB, true));
        TextView pay = pill("选账户  ﹀", GREEN, MINT, this::selectAccount);
        accountButton = pay;
        heading.addView(pay);
        add(price, heading);
        LinearLayout line = row();
        line.addView(text("¥", 33, INK, true));
        gap(line, 6);
        amount = input("0.00", 13);
        amount.setContentDescription("金额（元）");
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setTextSize(36);
        amount.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        amount.setShowSoftInputOnFocus(false);
        amount.setCursorVisible(false);
        amount.setLongClickable(false);
        amount.setOnClickListener(view -> hideInput());
        fill(line, amount);
        add(price, line);
        add(content, price);
        gap(content, 11);
        categoryBox = shortcuts();
        add(content, categoryBox);
        investment = fundChoice();
        add(content, investment);
        gap(content, 10);
        LinearLayout fields = card();
        merchant = inline(fields, "商户或商品名称", "选填", Facts.FIELD_LIMIT);
        rule(fields);
        note = inline(fields, "个人备注", "选填", Facts.FIELD_LIMIT);
        add(content, fields);
        LinearLayout extra = card();
        product = inline(extra, "商品或服务", "选填", Facts.FIELD_LIMIT);
        rule(extra);
        account = inline(extra, "资金账户", "例如现金", 28);
        rule(extra);
        channel = inline(extra, "支付渠道", "选填", 24);
        extra.setVisibility(View.GONE);
        account.setOnFocusChangeListener((v, active) -> {
            String current = account.getText().toString().trim();
            pay.setText(current.isEmpty() ? "选账户  ﹀" : current + "  ﹀");
        });
        pay.setMaxWidth(dp(173));
        pay.setMaxLines(1);
        pay.setEllipsize(android.text.TextUtils.TruncateAt.END);
        add(content, extra);
        add(content, pill("商品、账户与支付渠道  ﹀", GREEN, 0, () -> {
            hideInput();
            extra.setVisibility(extra.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        }));
        chooseKind(Entry.Kind.EXPENSE);
        LinearLayout keys = new EntryPad(host, amount).keyboard(this::save);
        int height = host.getResources().getConfiguration().screenHeightDp;
        if (height < FIXED_PAD_MIN_HEIGHT) {
            add(content, keys);
            gap(content, 12);
        } else {
            pad(keys, 17, 9);
            add(root, keys);
            watchKeyboard(root, keys, height);
        }
        root.setFocusableInTouchMode(true);
        root.requestFocus();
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
        showPrivate(new AlertDialog.Builder(host).setTitle("资金账户")
            .setItems(names, (d, index) -> {
                account.setText(index == 0 ? "" : names[index]);
                accountButton.setText(index == 0 ? "选账户  ﹀" : names[index] + "  ﹀");
            }).setNegativeButton("关闭", null));
    }

    private LinearLayout shortcuts() {
        LinearLayout box = card();
        LinearLayout grid = column();
        add(box, grid);
        category = text("细分分类", 13, GREEN, true);
        remember = new CheckBox(host);
        remember.setText("记住商户分类");
        remember.setTextColor(SUB);
        remember.setTextSize(12);
        LinearLayout detail = row();
        fill(detail, tap(category, 0, 12, () -> new CategoryDialogs(host).pick(path -> setPath(grid, path))));
        detail.addView(remember);
        detail.setVisibility(View.GONE);
        category.setMinHeight(dp(36));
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
                pad(item, 0, 6);
                item.addView(picture(icon, color, selected ? GREEN : tint(color), 37, 20), dp(37), dp(37));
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
        category.setText(Categories.label(draft));
        category.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.v_next, 0);
        ((View) category.getParent()).setVisibility(View.VISIBLE);
        remember.setVisibility(draft.getKind() == Entry.Kind.EXPENSE ? View.VISIBLE : View.GONE);
        populate(grid);
    }

    private void quickDate() {
        new DatePickerDialog(host, (view, year, month, day) -> {
            timestamp = LocalDateTime.of(year, month + 1, day, timestamp.getHour(), timestamp.getMinute());
            dateButton.setText(shortDate());
            new TimePickerDialog(host, (v, hour, minute) -> {
                timestamp = timestamp.withHour(hour).withMinute(minute);
                dateButton.setText(shortDate());
            }, timestamp.getHour(), timestamp.getMinute(), true).show();
        }, timestamp.getYear(), timestamp.getMonthValue() - 1, timestamp.getDayOfMonth()).show();
    }

    private String shortDate() {
        String day = timestamp.getMonthValue() + " 月 " + timestamp.getDayOfMonth() + " 日";
        if (host.getResources().getConfiguration().screenWidthDp < NARROW_WIDTH) {
            return day;
        }
        return day + "  " + CLOCK.format(timestamp);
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
        kinds.setBackground(surface(PAPER, 14));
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
        merchant = field("商户 / 对方", "未提供，可选填", draft.getMerchant(), Facts.FIELD_LIMIT);
        product = field("商品或服务", "例如午餐套餐、视频会员", details.product(), Facts.FIELD_LIMIT);
        categoryBox = categoryRow();
        add(content, categoryBox);
        note = field("个人备注", "选填，例如周末和家人聚餐", details.note(), Facts.FIELD_LIMIT);
        chooseKind(draft.getKind());
        if (draft.getFunding() == null) {
            account = field("资金账户", "如招商银行信用卡，仅填尾号", draft.getAccount(), 28);
        }
        channel = field("支付渠道", "如微信支付或支付宝", draft.getChannel(), 24);
        dates();
        if (original != null) {
            gap(content, 14);
            String extra = original.getPlatform().isEmpty() ? "" : "下单平台  ·  " + original.getPlatform() + "\n";
            add(content, small(extra + "记录来源  ·  " + original.sourceNames()));
            boolean order = original.from(Source.Family.ORDER) && original.sources().size() > 1;
            if (order && original.expense() > 0) {
                add(content, small("订单和付款凭证已合并，实付只计一次。"));
            }
            evidence("时间依据", original.timeBasis());
            evidence("消费场景", details.scene());
            evidence("商户来源", details.merchantSource());
            evidence("订单关联", details.deliveryBasis());
            evidence("商品来源", details.productSource());
            if (!original.pending()) {
                relatedText();
            }
        }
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
        investment.setVisibility(chosen == Entry.Kind.TRANSFER ? View.VISIBLE : View.GONE);
        boolean expense = chosen == Entry.Kind.EXPENSE;
        remember.setVisibility(expense && categoryChosen ? View.VISIBLE : View.GONE);
    }

    /**
     * 只展示有证据的交易细节。
     */
    private void evidence(String label, String value) {
        if (!value.isEmpty()) {
            gap(content, 5);
            add(content, small(label + "  ·  " + value));
        }
    }

    private LinearLayout categoryRow() {
        LinearLayout box = column();
        gap(box, 13);
        LinearLayout line = row();
        pad(line, 14, 13);
        fill(line, text("分类", 15, INK, true));
        category = text(Categories.label(draft), 15, GREEN, true);
        category.setMaxWidth(dp(200));
        line.addView(category);
        gap(line, 3);
        line.addView(glyph(R.drawable.v_next, SUB, 16));
        add(box, tap(line, MINT, 14, () -> new CategoryDialogs(host).pick(path -> {
            categoryChosen = true;
            Categories.assign(draft, path, PurchaseDetails.USER);
            category.setText(Categories.label(draft));
            basis.setText("由你选择，保存后保留这个分类");
            remember.setVisibility(draft.getKind() == Entry.Kind.EXPENSE ? View.VISIBLE : View.GONE);
        })));
        gap(box, 6);
        String reason = draft.details().basis();
        boolean unknown = draft.needsCategory() || reason.isEmpty();
        basis = small(unknown ? "可选择分类，信息不足时留待整理" : "分类依据  ·  " + reason);
        add(box, basis);
        remember = new CheckBox(host);
        remember.setText("记住这个商户，以后自动归到此类");
        remember.setTextColor(GREEN);
        remember.setTextSize(14);
        add(box, remember);
        return box;
    }

    private void dates() {
        gap(content, 15);
        add(content, text("交易时间", 13, SUB, true));
        gap(content, 7);
        LinearLayout pick = row();
        TextView day = text(DATE.format(timestamp), 14, GREEN, true);
        TextView time = text(CLOCK.format(timestamp), 14, GREEN, true);
        pad(day, 15, 14);
        pad(time, 20, 14);
        fill(pick, tap(day, PAPER, 14, () -> new DatePickerDialog(host, (view, year, month, date) -> {
            timestamp = LocalDateTime.of(year, month + 1, date, timestamp.getHour(), timestamp.getMinute());
            day.setText(DATE.format(timestamp));
        }, timestamp.getYear(), timestamp.getMonthValue() - 1, timestamp.getDayOfMonth()).show()));
        gap(pick, 12);
        pick.addView(tap(time, PAPER, 14, () -> new TimePickerDialog(host, (view, hour, minute) -> {
            timestamp = timestamp.withHour(hour).withMinute(minute).withSecond(0).withNano(0);
            time.setText(CLOCK.format(timestamp));
        }, timestamp.getHour(), timestamp.getMinute(), true).show()));
        add(content, pick);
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
                add(content, option(R.drawable.v_layers, "合并到已有账目", target, () -> new AlertDialog.Builder(host)
                    .setTitle("确定是同一笔？")
                    .setMessage(outcome + "\n" + target)
                    .setNegativeButton("取消", null)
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
                    host.selectMonth(java.time.YearMonth.from(timestamp));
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
        if (original.getFunding() != null && original.getFunding().linked()) {
            host.message("请先取消合并，再选择要移除的记录");
            return;
        }
        new AlertDialog.Builder(host)
            .setTitle("移除这笔记录？")
            .setMessage("从本机账本移除，保留防重复识别码。原支付平台的账单不受影响。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认移除", (d, i) -> {
                host.ledger().resolve(original, null, host::message);
                dialog.dismiss();
            }).show();
    }
}

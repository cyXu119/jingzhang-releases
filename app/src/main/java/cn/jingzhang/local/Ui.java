package cn.jingzhang.local;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Switch;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 供各账本页面共享的布局、配色和金额样式。
 */
class Ui {
    /**
     * 屏幕宽度小于此值时缩小边距，优先留出金额和操作按钮的位置，单位为 dp。
     */
    static final int NARROW_WIDTH = 360;

    /**
     * 窗口高度足够时才固定补记键盘，较矮的横屏窗口允许键盘跟随表单滚动，单位为 dp。
     */
    static final int FIXED_PAD_MIN_HEIGHT = 480;

    /**
     * 较长的金额在交易行使用小一档的字号。
     */
    static final int LONG_FIGURE = 10;

    static final int PAPER = 0xFFEEF2FB;
    static final int WHITE = Color.WHITE;
    static final int INK = 0xFF161D37;
    static final int SUB = 0xFF596682;
    static final int MUTED = 0xFF697593;
    static final int GREEN = 0xFF4755CC;
    static final int MINT = 0xFFE6E9FF;
    static final int LINE = 0xFFE7EBF6;
    static final int AMBER = 0xFF935113;
    static final int SAND = 0xFFFFEED6;
    static final int RED = 0xFFA43D32;
    static final int BLUE = 0xFF2367CF;
    static final int SKY = 0xFFE7F0FF;
    static final int SUCCESS = 0xFF08765E;
    static final int PALE = 0xFFE0F7F0;
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA);
    static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA);

    /**
     * 跨日凭证显示完整日期，核对时间显示到秒。
     */
    private static final DateTimeFormatter PROOF_DATE = DateTimeFormatter.ofPattern("yyyy.M.d", Locale.CHINA);
    /**
     * 同一分钟内的多次付款需用秒区分。
     */
    private static final DateTimeFormatter PROOF_TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.CHINA);

    final MainActivity host;

    Ui(MainActivity host) {
        this.host = host;
    }

    /**
     * 分类与导出对话框和账本使用相同的截屏保护。
     */
    Sheet showPrivate(Sheet.Builder builder) {
        return showPrivate(builder.create());
    }

    Sheet showPrivate(Sheet dialog) {
        dialog.show();
        return dialog;
    }

    static LocalDateTime local(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZONE);
    }

    static String title(Entry entry) {
        if (entry.investment()) {
            return PurchaseDetails.INVESTMENT;
        }
        String product = entry.details().product();
        boolean generic = Categories.merchantKey(entry.getMerchant()).isEmpty();
        boolean order = entry.from(Source.Family.ORDER) && !entry.getPlatform().isEmpty();
        if (generic && order) {
            return product.isEmpty() || entry.details().genericProduct() ? entry.getPlatform() : product;
        }
        if (generic && !product.isEmpty()) {
            return product;
        }
        if (!entry.getMerchant().isEmpty()) {
            return entry.getMerchant();
        }
        if (!entry.getPlatform().isEmpty()) {
            return entry.getPlatform();
        }
        if (!entry.getChannel().isEmpty()) {
            return entry.getChannel() + " · " + entry.getKind().caption();
        }
        if (entry.getForeign() != null) {
            String card = entry.getAccount().contains("信用卡") ? "信用卡" : "银行卡";
            return card + " · 外币" + entry.getKind().caption();
        }
        if (entry.getAccount().contains("信用卡") && entry.from(Source.Family.BANK)) {
            return "信用卡 · " + entry.getKind().caption();
        }
        if (!entry.getAccount().isEmpty()) {
            return entry.getAccount();
        }
        return entry.getKind() == Entry.Kind.EXPENSE ? entry.getCategory() + "消费" : entry.getKind().caption();
    }

    int dp(float value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }

    LinearLayout column() {
        LinearLayout result = new LinearLayout(host);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    LinearLayout row() {
        LinearLayout result = new LinearLayout(host);
        result.setOrientation(LinearLayout.HORIZONTAL);
        result.setGravity(Gravity.CENTER_VERTICAL);
        return result;
    }

    void pad(View item, int horizontal, int vertical) {
        item.setPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical));
    }

    void add(LinearLayout parent, View child) {
        parent.addView(child, new LinearLayout.LayoutParams(FILL, WRAP));
    }

    void fill(LinearLayout parent, View child) {
        parent.addView(child, new LinearLayout.LayoutParams(0, WRAP, 1f));
    }

    void gap(LinearLayout parent, int amount) {
        boolean vertical = parent.getOrientation() == LinearLayout.VERTICAL;
        View space = new View(host);
        parent.addView(space, vertical ? 1 : dp(amount), vertical ? dp(amount) : 1);
    }

    void rule(LinearLayout parent) {
        View line = new View(host);
        line.setBackgroundColor(LINE);
        parent.addView(line, FILL, Math.max(1, dp(0.5f)));
    }

    GradientDrawable surface(int color, float radius) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(color);
        result.setCornerRadius(dp(radius));
        return result;
    }

    LinearLayout card() {
        LinearLayout result = column();
        result.setBackground(surface(0xF9FFFFFF, 24));
        result.setElevation(dp(1));
        result.setOutlineSpotShadowColor(0x662F3D80);
        pad(result, 16, 4);
        return result;
    }

    <T extends View> T tap(T item, int color, int radius, Runnable action) {
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x225261DA), surface(color, radius),
            surface(WHITE, radius)));
        item.setOnClickListener(view -> action.run());
        item.setFocusable(true);
        return item;
    }

    TextView text(String value, float sp, int color, boolean bold) {
        TextView result = new TextView(host);
        result.setText(value);
        result.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        result.setTextColor(color);
        result.setIncludeFontPadding(false);
        result.setLineSpacing(dp(2), 1f);
        if (bold) {
            result.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        }
        return result;
    }

    TextView small(String value) {
        return text(value, 12, SUB, false);
    }

    TextView single(String value, float sp, int color, boolean bold) {
        TextView item = text(value, sp, color, bold);
        item.setMaxLines(1);
        item.setEllipsize(TextUtils.TruncateAt.END);
        return item;
    }

    void fit(TextView label, int min, int max) {
        label.setMaxLines(1);
        label.setAutoSizeTextTypeUniformWithConfiguration(min, max, 1, TypedValue.COMPLEX_UNIT_SP);
    }

    TextView heading(LinearLayout parent, String title) {
        gap(parent, 21);
        TextView label = text(title, 17, INK, true);
        add(parent, label);
        gap(parent, 11);
        return label;
    }

    TextView pill(String label, int foreground, int color, Runnable click) {
        TextView item = text(label, 13, foreground, true);
        item.setGravity(Gravity.CENTER);
        item.setMinHeight(dp(36));
        tap(item, color, 20, click);
        pad(item, 14, 7);
        return item;
    }

    TextView primary(String label, Runnable click) {
        TextView item = text(label, 16, WHITE, true);
        item.setGravity(Gravity.CENTER);
        item.setMinHeight(dp(50));
        GradientDrawable ink = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{0xFF5768ED, 0xFF5452D7});
        ink.setCornerRadius(dp(17));
        tap(item, GREEN, 17, click);
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x37FFFFFF), ink, surface(WHITE, 17)));
        pad(item, 12, 11);
        return item;
    }

    ImageView glyph(int id, int color, int size) {
        ImageView image = new ImageView(host);
        image.setImageResource(id);
        image.setColorFilter(color);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setAdjustViewBounds(true);
        image.setMinimumWidth(dp(size));
        image.setMinimumHeight(dp(size));
        image.setMaxWidth(dp(size));
        image.setMaxHeight(dp(size));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    FrameLayout picture(int id, int foreground, int color, int side, int inside) {
        FrameLayout result = new FrameLayout(host);
        result.setBackground(surface(color, side / 2f));
        result.setMinimumWidth(dp(side));
        result.setMinimumHeight(dp(side));
        result.addView(glyph(id, foreground, inside), new FrameLayout.LayoutParams(dp(inside), dp(inside),
            Gravity.CENTER));
        return result;
    }

    View actionIcon(int id, String description, int tint, int color, int size, Runnable action) {
        FrameLayout view = picture(id, tint, color, size, 19);
        view.setContentDescription(description);
        return tap(view, color, size / 2, action);
    }

    LinearLayout labels(String title, String detail) {
        LinearLayout labels = column();
        add(labels, text(title, 15, INK, true));
        if (!detail.isEmpty()) {
            gap(labels, 5);
            add(labels, small(detail));
        }
        return labels;
    }

    LinearLayout option(int icon, String name, String hint, Runnable action) {
        LinearLayout row = row();
        pad(row, 0, 13);
        row.addView(picture(icon, GREEN, MINT, 36, 19));
        gap(row, 12);
        fill(row, labels(name, hint));
        if (action != null) {
            gap(row, 5);
            row.addView(glyph(R.drawable.v_next, MUTED, 16));
            tap(row, Color.TRANSPARENT, 10, action);
        }
        return row;
    }

    int categoryIcon(String name) {
        return switch (name) {
            case Facts.GIFT, "人情" -> R.drawable.v_gift;
            case "订阅" -> R.drawable.v_layers;
            case "餐饮" -> R.drawable.v_meal;
            case "购物" -> R.drawable.v_shopping;
            case "交通" -> R.drawable.v_metro;
            case "日用" -> R.drawable.v_basket;
            case "居家" -> R.drawable.v_roof;
            case "娱乐" -> R.drawable.v_play;
            case "数码" -> R.drawable.v_phone;
            case "健康" -> R.drawable.v_health;
            case "学习" -> R.drawable.v_book;
            case "旅行" -> R.drawable.v_travel;
            default -> R.drawable.v_wallet;
        };
    }

    int categoryColor(String name) {
        return switch (name) {
            case Facts.GIFT -> 0xFFB93832;
            case "餐饮" -> 0xFFB15924;
            case "交通", "数码", "订阅" -> BLUE;
            case "购物", "娱乐" -> 0xFF785BAA;
            case "健康", "旅行" -> 0xFFAF5263;
            case "日用" -> SUCCESS;
            default -> GREEN;
        };
    }

    int tint(int color) {
        return Color.rgb((Color.red(color) + 6 * 255) / 7, (Color.green(color) + 6 * 255) / 7,
            (Color.blue(color) + 6 * 255) / 7);
    }

    static String yuan(long cents) {
        return cents < 0 ? "−¥" + Money.format(-cents) : "¥" + Money.format(cents);
    }

    static String amount(Entry row) {
        String sign = switch (row.getKind()) {
            case INCOME, REFUND -> "+";
            case EXPENSE -> "−";
            case TRANSFER -> "";
        };
        if (row.getCents() == null) {
            return row.getForeign() == null ? "待补金额" : sign + row.getForeign().display();
        }
        String prefix = row.estimated() ? "≈ " : "";
        return prefix + sign + Money.format(row.getCents());
    }

    /**
     * 带图标的次级操作。
     */
    LinearLayout iconPill(int icon, String label, Runnable action) {
        LinearLayout button = row();
        pad(button, 13, 8);
        button.setMinimumHeight(dp(38));
        button.addView(glyph(icon, GREEN, 16));
        gap(button, 6);
        button.addView(text(label, 13, GREEN, true));
        return tap(button, 0xEFFFFFFF, 22, action);
    }

    /**
     * 主页面标题栏保留与系统状态栏之间的呼吸空间。
     */
    LinearLayout titleBar(LinearLayout target, String title) {
        LinearLayout top = row();
        top.setMinimumHeight(dp(52));
        fill(top, single(title, 26, INK, true));
        add(target, top);
        return top;
    }

    /**
     * 二级页面统一返回进入前的页面。
     */
    LinearLayout header(LinearLayout target, String title) {
        LinearLayout top = row();
        top.setMinimumHeight(dp(52));
        top.addView(actionIcon(R.drawable.v_prev, "返回", INK, WHITE, 42, host::backPage));
        gap(top, 10);
        fill(top, single(title, 21, INK, true));
        add(target, top);
        gap(target, 14);
        return top;
    }

    /**
     * 点击整行时只执行一次业务动作，开关显示已保存的真实值。
     */
    View toggle(int icon, String name, String hint, boolean active, Runnable action) {
        LinearLayout item = option(icon, name, hint, null);
        Switch control = new Switch(host);
        control.setChecked(active);
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        gap(item, 6);
        item.addView(control);
        item.setContentDescription(name + (active ? "，已开启" : "，已关闭") + "。" + hint);
        return tap(item, Color.TRANSPARENT, 12, action);
    }

    /**
     * 一列标签和金额，金额过长时自动缩小字号。
     */
    void metricColumn(LinearLayout parent, String label, String value, int size) {
        metricColumn(parent, label, value, size, Gravity.START);
    }

    /**
     * 三列汇总使用居中布局，窄屏根据最短列的宽度缩小文字。
     */
    LinearLayout centeredMetric(LinearLayout parent, String label, String value, int size) {
        if (parent.getChildCount() > 0) {
            metricDivider(parent);
        }
        return metricColumn(parent, label, value, size, Gravity.CENTER_HORIZONTAL);
    }

    void metricDivider(LinearLayout parent) {
        View divider = new View(host);
        divider.setBackgroundColor(LINE);
        parent.addView(divider, Math.max(1, dp(0.7f)), dp(33));
    }

    private LinearLayout metricColumn(LinearLayout parent, String label, String value, int size, int alignment) {
        LinearLayout box = column();
        TextView caption = single(label, 13, SUB, false);
        caption.setGravity(alignment);
        add(box, caption);
        gap(box, 6);
        TextView number = single(value, size, INK, true);
        number.setGravity(alignment | Gravity.CENTER_VERTICAL);
        fit(number, 9, size);
        box.addView(number, FILL, dp(size + 8));
        fill(parent, box);
        return box;
    }

    /**
     * 交易详情中的键值行，长名称允许换行。
     */
    void pair(LinearLayout box, String name, String value) {
        LinearLayout line = row();
        pad(line, 0, 11);
        line.addView(text(name, 13, SUB, false));
        gap(line, 12);
        TextView right = text(value, 14, INK, true);
        right.setGravity(Gravity.END);
        fill(line, right);
        add(box, line);
    }

    /**
     * 输入与汇总页面通用的分段选项。
     */
    void segment(LinearLayout parent, String label, boolean active, Runnable action) {
        TextView item = text(label, 13, active ? GREEN : SUB, active);
        item.setGravity(Gravity.CENTER);
        item.setMinHeight(dp(38));
        item.setSelected(active);
        tap(item, active ? WHITE : Color.TRANSPARENT, 18, action);
        fill(parent, item);
    }

    /**
     * 选择项容器。
     */
    LinearLayout segments() {
        LinearLayout group = row();
        group.setBackground(surface(0xDCE2E8F7, 23));
        pad(group, 4, 4);
        return group;
    }

    /**
     * 控制页面上所有金额的可见性。
     */
    String shown(long value) {
        return host.masked() ? "••••" : yuan(value);
    }

    /**
     * 账本查询和个人信息输入不参与自动填充和输入法个性化学习。
     */
    EditText input(String hint, int max) {
        EditText value = new EditText(host);
        value.setHint(hint);
        value.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        value.setSaveEnabled(false);
        value.setSingleLine(true);
        value.setTextColor(INK);
        value.setHintTextColor(MUTED);
        value.setTextSize(15);
        value.setBackground(null);
        value.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        value.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        value.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        value.setMinHeight(dp(46));
        return value;
    }

    /**
     * 居中提示或标题。
     */
    void center(LinearLayout box, String value, int size, int shade, boolean bold) {
        TextView label = text(value, size, shade, bold);
        label.setGravity(Gravity.CENTER);
        add(box, label);
    }

    /**
     * 固定图形尺寸，旋转时不影响下方文字的测量。
     */
    void star(LinearLayout box, int size) {
        View star = new SoftLight.Orbit(host, host.motion());
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(dp(size), dp(size));
        layout.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(star, layout);
    }

    /**
     * 一行交易的实际支付渠道，不把支付公司显示为消费用途。
     */
    static String route(Entry entry) {
        if (!entry.getChannel().isEmpty()) {
            return entry.getChannel();
        }
        return entry.getAccount().isEmpty() ? entry.sourceNames() : entry.getAccount();
    }

    /**
     * 列表整行可点，方框只展示勾选状态，不消费触摸事件。
     */
    View selectionMark(boolean active) {
        android.widget.CheckBox tick = new android.widget.CheckBox(host);
        tick.setChecked(active);
        tick.setButtonTintList(ColorStateList.valueOf(active ? GREEN : SUB));
        tick.setFocusable(false);
        tick.setClickable(false);
        tick.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return tick;
    }

    /**
     * 同一来源名和通用的支付渠道不重复展示，跨日时额外保留已入账日期。
     */
    void proofRow(LinearLayout box, Entry entry, boolean pending, boolean differentDay) {
        gap(box, 8);
        LinearLayout line = row();
        TextView state = text(pending ? "待核对" : "已入账", 12, pending ? AMBER : SUCCESS, true);
        state.setBackground(surface(pending ? SAND : PALE, 8));
        pad(state, 6, 4);
        line.addView(state);
        gap(line, 8);
        String source = entry.sourceNames();
        String merchant = title(entry);
        boolean distinct = !merchant.equals(source) && !merchant.equals(source + " · " + entry.getKind().caption());
        boolean showName = distinct && !host.masked();
        if (showName && !Categories.merchantKey(entry.getMerchant()).isEmpty()) {
            source += " · " + merchant;
        }
        fill(line, text(source, 13, INK, false));
        gap(line, 6);
        String date = differentDay ? PROOF_DATE.format(local(entry.getTime())) + "\n" : "";
        TextView time = text(date + PROOF_TIME.format(local(entry.getTime())), 12, SUB, false);
        time.setGravity(Gravity.END);
        line.addView(time);
        add(box, line);
    }

    /**
     * 次要说明按需展开，风险提示、待处理状态和主要操作始终留在外面。
     */
    void disclosure(LinearLayout parent, String title, View details) {
        LinearLayout line = row();
        line.setMinimumHeight(dp(46));
        fill(line, text(title, 13, GREEN, true));
        View arrow = glyph(R.drawable.v_down, GREEN, 17);
        line.addView(arrow);
        details.setVisibility(View.GONE);
        line.setContentDescription("展开" + title);
        add(parent, tap(line, Color.TRANSPARENT, 12, () -> {
            boolean open = details.getVisibility() == View.GONE;
            details.setVisibility(open ? View.VISIBLE : View.GONE);
            arrow.setRotation(open ? 180f : 0f);
            line.setContentDescription((open ? "收起" : "展开") + title);
            if (open) {
                details.post(() -> details.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, details.getWidth(), details.getHeight()), false));
            }
        }));
        add(parent, details);
    }

    /**
     * 优先展示具体细分类，避免把上下级名称直接连成一串。
     */
    static String conciseCategory(Entry entry) {
        if (entry.getKind() != Entry.Kind.EXPENSE) {
            return entry.getKind().caption();
        }
        String part = entry.details().subcategory();
        return entry.needsCategory() || part.isEmpty() ? Categories.label(entry) : part;
    }

    /**
     * 在首页、账本和分析下钻中复用相同的交易样式。
     */
    View transaction(Entry entry, boolean withDate) {
        LinearLayout line = row();
        pad(line, 0, 11);
        boolean spend = entry.getKind() == Entry.Kind.EXPENSE;
        boolean coffee = entry.details().subcategory().contains("咖啡");
        int tone = spend ? categoryColor(entry.getCategory()) : SUCCESS;
        int icon = switch (entry.getKind()) {
            case REFUND -> R.drawable.v_refund;
            case INCOME -> R.drawable.v_income;
            case TRANSFER -> R.drawable.v_transfer;
            case EXPENSE -> categoryIcon(entry.getCategory());
        };
        if (spend && entry.details().subcategory().contains("打车")) {
            icon = R.drawable.v_car;
        } else if (spend && entry.details().subcategory().contains("网购")) {
            icon = R.drawable.v_bag;
        }
        if (spend && coffee) {
            tone = 0xFF734CAA;
            icon = R.drawable.v_coffee;
        }
        boolean narrow = host.getResources().getConfiguration().screenWidthDp < NARROW_WIDTH;
        int side = narrow ? 34 : 41;
        FrameLayout image = picture(icon, tone, tint(tone), side, narrow ? 18 : 21);
        image.setBackground(surface(tint(tone), narrow ? 12 : 14));
        line.addView(image, dp(side), dp(side));
        gap(line, narrow ? 8 : 11);
        LinearLayout captions = column();
        String name = title(entry);
        add(captions, single(name, 15, INK, true));
        String product = entry.details().product();
        boolean detail = !withDate && !host.masked();
        boolean distinct = !product.isEmpty() && !product.equals(name);
        boolean showProduct = detail && distinct;
        if (showProduct && !entry.details().genericProduct()) {
            gap(captions, 3);
            add(captions, single(product, 12, SUB, false));
        }
        gap(captions, 5);
        String time = (withDate ? STAMP : CLOCK).format(local(entry.getTime()));
        String tag = conciseCategory(entry);
        String via = entry.getFunding() == null ? route(entry) : "组合支付";
        boolean usefulRoute = !host.masked() && !via.isEmpty() && !name.equals(via) && !name.startsWith(via + " · ");
        String secondary = usefulRoute && !withDate ? time + "  ·  " + via : time;
        TextView context = single(secondary, 12, SUB, false);
        fit(context, 10, 12);
        add(captions, context);
        fill(line, captions);
        gap(line, 6);
        LinearLayout summary = column();
        summary.setGravity(Gravity.END);
        boolean credit = entry.getKind() == Entry.Kind.INCOME || entry.getKind() == Entry.Kind.REFUND;
        String figure = host.masked() ? "••••" : amount(entry);
        int size = figure.length() > LONG_FIGURE ? 13 : 16;
        TextView value = single(figure, size, credit ? SUCCESS : INK, true);
        fit(value, 10, size);
        int maxWidth = dp(host.getResources().getConfiguration().screenWidthDp * 0.37f);
        value.setMaxWidth(maxWidth);
        summary.addView(value, WRAP, WRAP);
        gap(summary, 4);
        TextView group = single(tag, 12, entry.needsCategory() ? AMBER : SUB, false);
        fit(group, 10, 12);
        group.setMaxWidth(maxWidth);
        summary.addView(group, WRAP, WRAP);
        line.addView(summary);
        return tap(line, Color.TRANSPARENT, 14, () -> host.detail(entry));
    }
}

package cn.jingzhang.local;

import android.app.AlertDialog;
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
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 供各账本页面共享的布局、配色和金额样式。
 */
class Ui {
    static final int PAPER = 0xFFF5F6F2;
    static final int WHITE = Color.WHITE;
    static final int INK = 0xFF172E29;
    static final int SUB = 0xFF5B716B;
    static final int MUTED = 0xFF74847E;
    static final int GREEN = 0xFF126450;
    static final int MINT = 0xFFE0F2EB;
    static final int LINE = 0xFFE7ECE7;
    static final int AMBER = 0xFF935113;
    static final int SAND = 0xFFFFEED6;
    static final int RED = 0xFFA43D32;
    static final int BLUE = 0xFF366BA0;
    static final int SKY = 0xFFE7F0FF;
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA);
    static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA);

    final MainActivity host;

    Ui(MainActivity host) {
        this.host = host;
    }

    /**
     * 分类与导出对话框和账本使用相同的截屏保护。
     */
    AlertDialog showPrivate(AlertDialog.Builder builder) {
        return showPrivate(builder.create());
    }

    AlertDialog showPrivate(AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (host.ledger().options().privateMode() && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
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
        result.setBackground(surface(WHITE, 21));
        pad(result, 17, 7);
        return result;
    }

    <T extends View> T tap(T item, int color, int radius, Runnable action) {
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22126450), surface(color, radius),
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
        tap(item, GREEN, 16, click);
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
            case "餐饮" -> R.drawable.v_coffee;
            case "购物" -> R.drawable.v_shopping;
            case "交通" -> R.drawable.v_car;
            case "日用" -> R.drawable.v_bag;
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
            default -> GREEN;
        };
    }

    int tint(int color) {
        return Color.rgb((Color.red(color) + 6 * 255) / 7, (Color.green(color) + 6 * 255) / 7,
            (Color.blue(color) + 6 * 255) / 7);
    }

    static String yuan(long cents) {
        return "¥ " + Money.format(cents);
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
}

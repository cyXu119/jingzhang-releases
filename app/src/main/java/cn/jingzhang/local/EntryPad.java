package cn.jingzhang.local;

import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 手动补记时展示十进制金额键盘，编辑已有记录仍使用可定位光标的系统键盘。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class EntryPad extends Ui {
    /**
     * 输入阶段允许小数点，保存时仍按账本上限校验。
     */
    private static final java.util.regex.Pattern INPUT = java.util.regex.Pattern.compile("[0-9]{0,10}([.][0-9]{0,2})?");

    /**
     * 与原有金额校验使用同一输入框，避免维护两份金额。
     */
    private final EditText amount;

    EntryPad(MainActivity host, EditText amount) {
        super(host);
        this.amount = amount;
        amount.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL) {
                fitNumber();
            }
        });
    }

    LinearLayout keyboard(Runnable submit) {
        LinearLayout grid = row();
        int height = host.getResources().getConfiguration().screenHeightDp;
        int size = Math.max(44, Math.min(54, (height - 610) / 4));
        int space = 8;
        String[][] columns = {{"1", "4", "7", "."}, {"2", "5", "8", "0"}, {"3", "6", "9", "00"}};
        for (String[] keys : columns) {
            LinearLayout stack = column();
            for (String key : keys) {
                TextView item = text(key, 22, INK, true);
                item.setGravity(Gravity.CENTER);
                if (stack.getChildCount() > 0) {
                    gap(stack, space);
                }
                stack.addView(tap(item, WHITE, 16, () -> press(key)), FILL, dp(size));
            }
            fill(grid, stack);
            gap(grid, space);
        }
        LinearLayout tools = column();
        View erase = actionIcon(R.drawable.v_erase, "退格", INK, WHITE, 32, () -> press("退格"));
        tools.addView(erase, FILL, dp(size));
        gap(tools, space);
        tools.addView(pill("清空", GREEN, WHITE, () -> press("清空")), FILL, dp(size));
        gap(tools, space);
        tools.addView(primary("保存", submit), FILL, dp(size * 2 + space));
        fill(grid, tools);
        return grid;
    }

    private void press(String key) {
        host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(amount.getWindowToken(), 0);
        if (host.getResources().getConfiguration().screenHeightDp >= FIXED_PAD_MIN_HEIGHT) {
            amount.requestFocus();
        }
        String current = amount.getText().toString();
        String next = switch (key) {
            case "清空" -> "";
            case "退格" -> current.isEmpty() ? "" : current.substring(0, current.length() - 1);
            case "." -> current.isEmpty() ? "0." : current + ".";
            default -> current + key;
        };
        if (next.startsWith("0") && !next.startsWith("0.")) {
            next = next.replaceFirst("^0+(?!$)", "");
        }
        if (!INPUT.matcher(next).matches()) {
            return;
        }
        amount.setError(null);
        amount.setText(next);
        amount.setSelection(next.length());
        fitNumber();
    }

    /**
     * 保留账户入口的空间，按数字实际宽度收缩长金额。
     */
    private void fitNumber() {
        int width = amount.getWidth() - amount.getCompoundPaddingLeft() - amount.getCompoundPaddingRight();
        if (width <= 0) {
            return;
        }
        android.graphics.Paint paint = new android.graphics.Paint(amount.getPaint());
        float size = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 32,
            amount.getResources().getDisplayMetrics());
        paint.setTextSize(size);
        String number = amount.length() == 0 ? "0.00" : amount.getText().toString();
        float measured = paint.measureText(number);
        float scaled = size * Math.min(1f, (width - dp(3)) / Math.max(1f, measured));
        amount.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(dp(12), scaled));
    }
}

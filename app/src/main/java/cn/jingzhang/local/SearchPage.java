package cn.jingzhang.local;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 本机查账。金额按分精确匹配，资金账户按组合支付的实际来源筛选。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class SearchPage extends Ui {
    /**
     * 每次只渲染一屏以上的有限行数。
     */
    private static final int PAGE = 30;

    /**
     * 仅保存筛选日期，不保存关键字。
     */
    private static final String SEARCH_DATE = "searchDate";

    /**
     * 续费快捷筛选也识别明确的连续包月描述。
     */
    private static final String RENEW = "自动续费";

    /**
     * 仅在当前活动内保留关键词。
     */
    private String keyword = "";

    /**
     * 账户筛选与关键词可叠加。
     */
    private String account = "";

    /**
     * AI 打开的细分类。
     */
    private String category = "";

    /**
     * 空值表示所有日期。
     */
    private LedgerPeriod period = LedgerPeriod.month(YearMonth.now(ZONE));

    /**
     * 当前展开的条数。
     */
    private int limit = PAGE;

    SearchPage(MainActivity host) {
        super(host);
    }

    void reset(String text, YearMonth month) {
        range(text, month == null ? null : LedgerPeriod.month(month));
    }

    void range(String text, LedgerPeriod target) {
        keyword = text;
        account = "";
        category = "";
        period = target;
        limit = PAGE;
    }

    void account(String name, LedgerPeriod target) {
        range("", target);
        account = name;
    }

    void today(LocalDate date) {
        range("", new LedgerPeriod(LedgerPeriod.Unit.DAY, date));
    }

    void expenses(String path, YearMonth month) {
        reset("", month);
        category = path;
    }

    /**
     * 系统重建页面时只保留日期范围，不把搜索词或账户写进状态。
     */
    void save(android.os.Bundle out) {
        out.putString(SEARCH_DATE, period == null ? "" : period.anchor().toString());
        if (period != null) {
            out.putString("searchUnit", period.unit().name());
        }
    }

    void restore(android.os.Bundle state) {
        if (state.containsKey(SEARCH_DATE)) {
            String date = state.getString(SEARCH_DATE, "");
            String unit = state.getString("searchUnit", LedgerPeriod.Unit.MONTH.name());
            period = date.isEmpty() ? null : new LedgerPeriod(LedgerPeriod.Unit.valueOf(unit), LocalDate.parse(date));
        }
    }

    void show(LinearLayout page) {
        header(page, "查一笔账");
        if (host.masked()) {
            add(page, small("金额已隐藏，请先在首页显示金额再查询。"));
            return;
        }
        if (!category.isEmpty()) {
            add(page, pill(Categories.display(category) + "  ·  支出  ×", GREEN, WHITE, () -> {
                category = "";
                host.renderTop();
            }));
            gap(page, 10);
        }
        if (!account.isEmpty()) {
            add(page, pill(account + "  ×", GREEN, WHITE, () -> {
                account = "";
                host.renderTop();
            }));
            gap(page, 8);
            add(page, small("只展示使用这个账户的支出。组合付款显示整笔实付金额。"));
            gap(page, 9);
        }
        LinearLayout results = column();
        EditText query = field(page, results);
        heading(page, "常查内容");
        LinearLayout shortcuts = row();
        for (String word : new String[]{"外卖", "微信支付", RENEW, "退款"}) {
            if (shortcuts.getChildCount() > 0) {
                gap(shortcuts, 6);
            }
            TextView item = pill(word, GREEN, WHITE, () -> {
                query.setText(word);
                query.setSelection(word.length());
                hideKeys(query);
            });
            pad(item, 1, 9);
            fill(shortcuts, item);
        }
        add(page, shortcuts);
        add(page, results);
        matches(results);
    }

    private void hideKeys(EditText query) {
        host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(query.getWindowToken(), 0);
        query.clearFocus();
    }

    private EditText field(LinearLayout page, LinearLayout results) {
        LinearLayout box = row();
        box.setBackground(surface(WHITE, 23));
        pad(box, 12, 4);
        box.addView(glyph(R.drawable.v_search, SUB, 20));
        gap(box, 8);
        EditText query = input("搜商户、金额、渠道或分类", 80);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setText(keyword);
        query.setSelection(query.length());
        query.setOnEditorActionListener((v, action, event) -> {
            hideKeys(query);
            return true;
        });
        fill(box, query);
        View clear = actionIcon(R.drawable.v_close, "清空关键词", SUB, PAPER, 34, () -> query.setText(""));
        clear.setVisibility(query.length() == 0 ? View.GONE : View.VISIBLE);
        box.addView(clear);
        add(page, box);
        query.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                // 在完整文本变化后统一刷新结果。
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                // 不在输入过程中修改文本或选择区。
            }

            @Override
            public void afterTextChanged(Editable text) {
                keyword = text.toString().trim();
                clear.setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
                limit = PAGE;
                matches(results);
            }
        });
        return query;
    }

    private void matches(LinearLayout results) {
        results.removeAllViews();
        gap(results, 18);
        String key = keyword.toLowerCase(Locale.ROOT);
        Long amount = Money.parse(key);
        List<Entry> found = new ArrayList<>();
        for (Entry entry : host.ledger().entries()) {
            if (!entry.posted()) {
                continue;
            }
            if (inScope(entry) && matchesQuery(entry, key, amount)) {
                found.add(entry);
            }
        }
        LinearLayout bar = row();
        fill(bar, single("共 " + found.size() + " 笔", 15, INK, true));
        String span = period == null ? "全部日期" : period.label();
        TextView range = pill(span + " ﹀", GREEN, WHITE, this::chooseRange);
        range.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.64f));
        fit(range, 10, 13);
        bar.addView(range);
        add(results, bar);
        gap(results, 10);
        LinearLayout box = card();
        if (found.isEmpty()) {
            pad(box, 14, 22);
            center(box, "没有匹配的已入账记录", 15, SUB, false);
            gap(box, 9);
            center(box, "换个关键词，或查看所有月份", 13, MUTED, false);
        }
        for (int i = 0; i < Math.min(found.size(), limit); i++) {
            if (i > 0) {
                rule(box);
            }
            add(box, transaction(found.get(i), true));
        }
        add(results, box);
        gap(results, 14);
        if (found.size() > limit) {
            add(results, pill("显示更多", GREEN, WHITE, () -> {
                limit += PAGE;
                matches(results);
            }));
        } else if (offerInsight()) {
            YearMonth target = YearMonth.from(period.anchor());
            LedgerStats month = LedgerStats.month(host.ledger().entries(), target);
            int count = month.expenses(LedgerStats.DELIVERY).size();
            boolean relevant = key.isEmpty() || key.contains("外卖");
            if (count > 0 && relevant) {
                LinearLayout insight = card();
                add(insight, option(R.drawable.v_sparkle, target.getMonthValue() + " 月外卖花了多少？",
                    "查看 " + count + " 笔外卖和上月的对比", () -> host.observe(LedgerStats.DELIVERY, target)));
                add(results, insight);
            }
        }
    }

    private boolean offerInsight() {
        boolean full = period != null && period.unit() == LedgerPeriod.Unit.MONTH;
        boolean plain = account.isEmpty() && category.isEmpty();
        return full && plain && host.ledger().options().summaries();
    }

    private boolean inScope(Entry entry) {
        LocalDate date = local(entry.getTime()).toLocalDate();
        if (period != null && !period.contains(date)) {
            return false;
        }
        if (!category.isEmpty()) {
            if (entry.getKind() != Entry.Kind.EXPENSE || !LedgerStats.matches(entry, category)) {
                return false;
            }
            return !date.isAfter(LocalDate.now(ZONE));
        }
        if (account.isEmpty()) {
            return true;
        }
        if (entry.getKind() != Entry.Kind.EXPENSE) {
            return false;
        }
        Map<String, Long> sources = new LinkedHashMap<>();
        Funding.allocate(sources, entry);
        return sources.containsKey(account);
    }

    private boolean matchesQuery(Entry entry, String key, Long amount) {
        if (key.isEmpty()) {
            return true;
        }
        if (amount != null) {
            return amount.equals(entry.getCents());
        }
        PurchaseDetails detail = entry.details();
        String fields = String.join(" ", title(entry), entry.getMerchant(), detail.product(), entry.getChannel(),
            entry.getPlatform(), entry.getAccount(), entry.getKind().caption(), Categories.label(entry),
            LedgerStats.group(entry), Categories.path(entry), entry.sourceNames(), detail.scene());
        if (RENEW.equals(key)) {
            return Facts.any(fields, RENEW, "连续包月", "会员续费");
        }
        return fields.toLowerCase(Locale.ROOT).contains(key);
    }

    private void chooseRange() {
        LedgerPeriod current = period == null ? LedgerPeriod.month(YearMonth.now(ZONE)) : period;
        new PeriodPicker(host, current, choice -> {
            period = choice;
            limit = PAGE;
            host.renderTop();
        }).show(false, true);
    }
}

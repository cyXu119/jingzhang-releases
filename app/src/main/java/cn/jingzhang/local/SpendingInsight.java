package cn.jingzhang.local;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 以同一时点的账本快照做本机对比，页面只展示可从账目复算的结论。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class SpendingInsight {
    /**
     * 只按账本已识别的细分类挑选可比较的影音服务。
     */
    static final String VIDEO = "订阅/影音会员";

    /**
     * 同时核对的会员数量。
     */
    static final int PAIR_SIZE = 2;

    /**
     * 分析月份。
     */
    final YearMonth period;

    /**
     * 当前月份截至今天或历史整月。
     */
    final LedgerStats now;

    /**
     * 上月同期。
     */
    final LedgerStats before;

    SpendingInsight(List<Entry> all, YearMonth period, LocalDate today) {
        this.period = period;
        boolean current = YearMonth.from(today).equals(period);
        now = current ? LedgerStats.through(all, today) : LedgerStats.month(all, period);
        before = now.previous(all, today);
    }

    /**
     * 首选有对比依据的外卖和饮品，其余情况用本期已识别的主要分类。
     */
    String topic() {
        if (!now.expenses(LedgerStats.DELIVERY).isEmpty()) {
            return LedgerStats.DELIVERY;
        }
        if (!now.expenses(LedgerStats.COFFEE).isEmpty()) {
            return LedgerStats.COFFEE;
        }
        for (Map.Entry<String, Long> item : now.distribution(false)) {
            if (!item.getKey().equals(Categories.UNASSIGNED)) {
                return item.getKey();
            }
        }
        return "";
    }

    /**
     * 日期接近或金额相同都不能证明发生了续费。只对两家不同商户的未退款支出发问。
     */
    List<Entry> memberships() {
        List<Entry> candidates = new ArrayList<>();
        Set<String> refunds = new HashSet<>();
        for (Entry entry : now.rows()) {
            if (entry.getKind() == Entry.Kind.REFUND) {
                refunds.add(entry.getRelated());
            }
        }
        Set<String> merchants = new HashSet<>();
        for (Entry item : now.expenses(VIDEO)) {
            String store = Categories.merchantKey(item.getMerchant());
            if (store.isEmpty() || refunds.contains(item.getId())) {
                continue;
            }
            if (merchants.add(store)) {
                candidates.add(item);
            }
            if (candidates.size() == PAIR_SIZE) {
                break;
            }
        }
        return candidates;
    }

    static String name(String path) {
        if (path.isEmpty()) {
            return "全部";
        }
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /**
     * 仅按事实陈述付款频率与均价的变化，不将退款或缺少数据解释成省钱。
     */
    String reason(String path) {
        List<Entry> recent = now.expenses(path);
        List<Entry> earlier = before.expenses(path);
        if (recent.isEmpty() || earlier.isEmpty()) {
            return "有两期同类支出后，就能分清是次数变了，还是每次花的钱变了。";
        }
        int change = recent.size() - earlier.size();
        long unit = unit(recent) - unit(earlier);
        String frequency = change == 0 ? "次数相同" : (change < 0 ? "少了 " : "多了 ") + Math.abs(change) + " 次";
        String price = unit == 0 ? "每笔均价持平"
            : "每笔平均" + (unit < 0 ? "少花 " : "多花 ") + Money.format(Math.abs(unit)) + " 元";
        return "与上月同期相比，" + frequency + "，" + price + "。";
    }

    static long unit(List<Entry> purchases) {
        return LedgerStats.average(LedgerStats.paid(purchases), purchases.size());
    }
}

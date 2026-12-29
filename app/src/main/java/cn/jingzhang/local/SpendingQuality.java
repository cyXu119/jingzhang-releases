package cn.jingzhang.local;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 统计已入账消费的分类依据和凭证构成。只接收账本的可见记录，组合支付只计总额。
 * 待核对、缺金额、待汇率三类记录均不进入金额分母。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class SpendingQuality {
    static final String CROSS = "multiple";
    static final String SINGLE = "single";
    static final String MANUAL = "manual";
    static final String CONFIRMED = "selected";
    static final String DETAILS = "inferred";
    static final String PLATFORM = "platform_only";
    static final String UNKNOWN = "insufficient";
    static final int RECENT_DAYS = 3;
    private static final int BASE_DAYS = 14;
    private static final int ACTIVE_DAYS = 4;
    private static final int BANK_DAYS = 2;

    /**
     * 当期消费原额，不减退款。
     */
    private long gross;
    /**
     * 由人工、明确商户规则或账单分类支持的消费原额。
     */
    private long specified;
    /**
     * 按商品、商户或通知内容推断的消费原额。
     */
    private long inferred;
    /**
     * 只有下单平台提供分类依据的消费原额。
     */
    private long platform;
    /**
     * 具有多类来源的消费笔数。
     */
    private int multiple;
    /**
     * 单类自动来源的消费笔数。
     */
    private int single;
    /**
     * 仅有手工来源的消费笔数。
     */
    private int manual;
    /**
     * 有金额争议或需要人工选择的收支记录。
     */
    private int review;
    /**
     * 缺金额且不需要打扰用户的提醒数。
     */
    private int missing;
    /**
     * 暂待汇率的记录数。
     */
    private int waiting;
    /**
     * 已入账但还没有分类的消费笔数。
     */
    private int unassigned;
    /**
     * 来自配送通知补充的商户数，按消费计。
     */
    private int enriched;

    SpendingQuality(List<Entry> rows) {
        for (Entry row : rows) {
            if (row.getIgnored()) {
                continue;
            }
            if (row.awaitingRate()) {
                waiting++;
            } else if (row.awaitingAmount()) {
                missing++;
            } else if (row.needsReview()) {
                review++;
            } else if (row.posted() && row.getKind() == Entry.Kind.EXPENSE) {
                count(row);
            }
        }
    }

    private void count(Entry row) {
        long amount = row.getCents();
        gross = Math.addExact(gross, amount);
        if (row.needsCategory()) {
            unassigned++;
        }
        if (!row.details().deliveryBasis().isEmpty()) {
            enriched++;
        }
        String proof = evidence(row);
        if (CROSS.equals(proof)) {
            multiple++;
        } else if (SINGLE.equals(proof)) {
            single++;
        } else {
            manual++;
        }
        String basis = purpose(row);
        if (CONFIRMED.equals(basis)) {
            specified += amount;
        } else if (DETAILS.equals(basis)) {
            inferred += amount;
        } else if (PLATFORM.equals(basis)) {
            platform += amount;
        }
    }

    /**
     * 同一钱包的通知、支付页和账单归为一类，银行推送和银行短信也只算一类。
     */
    static String evidence(Entry row) {
        boolean bank = row.from(Source.Family.BANK) || row.from(Source.Family.MESSAGE);
        bank |= row.getFunding() != null && row.getFunding().linked();
        boolean wallet = row.from(Source.Family.WALLET) || row.from(Source.Family.RECEIPT)
            || row.from(Source.Family.BILL);
        boolean order = row.from(Source.Family.ORDER);
        int types = (bank ? 1 : 0) + (wallet ? 1 : 0) + (order ? 1 : 0);
        if (types == 0) {
            return MANUAL;
        }
        return types > 1 ? CROSS : SINGLE;
    }

    /**
     * 付款证据丰富不代表知道用途。平台推断、笼统的其他和缺少依据的旧记录单列。
     */
    static String purpose(Entry row) {
        String basis = row.details().basis();
        boolean generic = Facts.OTHER.equals(row.getCategory()) && row.details().subcategory().isEmpty();
        if (generic || PurchaseDetails.LEGACY.equals(basis)) {
            return UNKNOWN;
        }
        if (Categories.PLATFORM.equals(basis)) {
            return PLATFORM;
        }
        boolean selected = PurchaseDetails.USER.equals(basis) || PurchaseDetails.RULE.equals(basis);
        if (selected || PurchaseDetails.BILL.equals(basis)) {
            return CONFIRMED;
        }
        if (basis.isEmpty() && !Facts.GIFT.equals(row.getCategory())) {
            return UNKNOWN;
        }
        return DETAILS;
    }

    /**
     * 仅提示之前常用、近几个完整日仍有银行扣款、但缺少相应钱包记录的渠道。
     */
    static boolean bankOnly(List<Entry> rows, Source wallet, LocalDate end, long enabledSince) {
        LocalDate recent = end.minusDays(RECENT_DAYS - 1L);
        long from = recent.minusDays(BASE_DAYS).atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        long cutoff = recent.atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        long until = end.plusDays(1).atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        if (enabledSince > cutoff) {
            return false;
        }
        Set<LocalDate> prior = new HashSet<>();
        Set<LocalDate> banking = new HashSet<>();
        for (Entry row : rows) {
            boolean within = row.getTime() >= Math.max(enabledSince, from) && row.getTime() < until;
            boolean payment = row.posted() && row.getKind() == Entry.Kind.EXPENSE;
            if (!within || !payment) {
                continue;
            }
            if (!wallet.label().equals(row.getChannel())) {
                continue;
            }
            boolean bank = row.from(Source.Family.BANK) || row.from(Source.Family.MESSAGE);
            if (row.getTime() < cutoff) {
                if (row.sources().contains(wallet)) {
                    prior.add(Ui.local(row.getTime()).toLocalDate());
                }
            } else if (row.sources().contains(wallet) || row.from(Source.Family.RECEIPT)) {
                return false;
            } else if (bank && !row.from(Source.Family.BILL)) {
                banking.add(Ui.local(row.getTime()).toLocalDate());
            }
        }
        return prior.size() >= ACTIVE_DAYS && banking.size() >= BANK_DAYS;
    }

    long gross() {
        return gross;
    }

    long specified() {
        return specified;
    }

    long inferred() {
        return inferred;
    }

    long explained() {
        return specified + inferred;
    }

    long platform() {
        return platform;
    }

    long unknown() {
        return gross - explained() - platform;
    }

    int multiple() {
        return multiple;
    }

    int single() {
        return single;
    }

    int manual() {
        return manual;
    }

    int review() {
        return review;
    }

    int missing() {
        return missing;
    }

    int waiting() {
        return waiting;
    }

    int unassigned() {
        return unassigned;
    }

    int enriched() {
        return enriched;
    }
}

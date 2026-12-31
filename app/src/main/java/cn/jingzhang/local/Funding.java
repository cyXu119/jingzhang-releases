package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付宝组合支付中，银行卡和钱包各自承担的金额。只有总额参与收支统计。
 */
final class Funding {
    static final String FUND = "余额宝";
    static final String BALANCE = "支付宝余额";
    static final String OTHER = "支付宝其他资金";
    static final long WINDOW_MS = 60_000L;
    private static final long CARD_WINDOW_MS = 15_000L;
    private static final long REMINDER_WINDOW_MS = 5_000L;
    private static final String MONEY = "(?:人民币|¥)?\\s*(\\d{1,3}(?:,\\d{3})+|\\d{1,8})(\\.\\d{1,2})?\\s*元?(?![\\d.])";
    private static final String LINK = "\\s*(?:支付|付款|支出|扣款|扣除|使用|付)?\\s*[:(]?\\s*";
    private static final Pattern PAID = Pattern.compile("(?:实际支付|实际付款|实付金额|实付|实扣金额)" + LINK + MONEY);
    private static final Pattern TOTAL = Pattern.compile(
        "(?:共计支付|共支付|总金额|交易金额|支付成功|付款成功|支付金额|有一笔|合计)" + LINK + MONEY);
    private static final Pattern BANK = Pattern.compile(
        "(?:招商银行|招行|交通银行|交行|广发银行|广发)(?:信用卡|借记卡|储蓄卡|一卡通)?"
            + "(?:\\s*(?:\\(尾号|\\(|尾号|\\*{2,}|·)\\s*\\d{4}\\)?)?");
    private static final Pattern WALLET = Pattern.compile("余额宝(?:\\s*\\(\\s*转出资金付款\\s*\\))?|支付宝余额|账户余额|余额");
    private static final Pattern COMPONENT = Pattern.compile(LINK + MONEY);
    private static final Pattern BETWEEN_METHODS = Pattern.compile("\\s*[+&]\\s*");
    private static final Pattern METHOD_END = Pattern.compile("\\s*。?");

    /**
     * 银行或信用卡简称，最多保留尾号。
     */
    private final String card;

    /**
     * 银行卡支付部分，单位为分。只有两种支付方式时留空，等银行扣款补齐。
     */
    private final Long cents;

    /**
     * 除银行卡以外的资金来源。
     */
    private final String wallet;

    /**
     * 已经核对过的银行记录编号。尚未收到银行提醒时为空。
     */
    private final String partId;

    Funding(String card, Long cents, String wallet, String partId) {
        this.card = card;
        this.cents = cents;
        this.wallet = wallet;
        this.partId = partId;
    }

    String card() {
        return card;
    }

    Long cents() {
        return cents;
    }

    String wallet() {
        return wallet;
    }

    String partId() {
        return partId;
    }

    boolean conflictsWith(Funding other) {
        if (other == null) {
            return false;
        }
        boolean amounts = cents != null && other.cents != null && !cents.equals(other.cents);
        boolean bank = !Facts.bank(card).equals(Facts.bank(other.card));
        String tail = Facts.tail(card);
        String otherTail = Facts.tail(other.card);
        boolean known = !tail.isEmpty() && !otherTail.isEmpty();
        boolean cards = known && !tail.equals(otherTail) || Book.differentCardTypes(card, other.card);
        return amounts || cards || bank || !wallet.equals(other.wallet);
    }

    boolean linked() {
        return !partId.isEmpty();
    }

    boolean validFor(Entry total) {
        if (total.getKind() != Entry.Kind.EXPENSE || total.getCents() == null) {
            return false;
        }
        if (card.isEmpty() || wallet.isEmpty()) {
            return false;
        }
        return cents == null ? !linked() : cents > 0 && cents < total.getCents();
    }

    private static Long money(Matcher match) {
        String fraction = match.group(2);
        return Money.parse(match.group(1) + (fraction == null ? "" : fraction));
    }

    /**
     * 支付宝有时只在两种付款方式之间显示加号，省略“组合支付”标题。
     */
    static boolean combination(String text) {
        return declared(text) || Facts.any(text, "+", "&") && text.contains("余额");
    }

    /**
     * 兼容付款结果和导出账单中的组合支付名称。
     */
    private static boolean declared(String text) {
        return Facts.any(text, "组合支付", "组合付款", "混合支付", "组合扣款", "联合支付");
    }

    /**
     * 以支付方明确给出的实付金额为准。分项未给出时只标记资金来源，不把余额或卡尾号当成扣款。
     */
    static void read(Entry entry, String text, boolean bill) {
        if (entry.getKind() != Entry.Kind.EXPENSE || Money.foreign(text)) {
            return;
        }
        if (!combination(text)) {
            return;
        }
        Matcher bank = BANK.matcher(text);
        Matcher wallet = WALLET.matcher(text);
        if (!wallet.find() || !bank.find()) {
            return;
        }
        String card = Facts.account(bank.group(), "");
        String remainder = wallet.group().startsWith(FUND) ? FUND : BALANCE;
        Long paid = amountAfter(text, bank.end());
        Long rest = amountAfter(text, wallet.end());
        boolean itemized = paid != null || rest != null;
        if (!bill && itemized) {
            entry.setCents(explicitTotal(text));
        }
        boolean methodsOnly = !itemized && !declared(text);
        boolean unmarked = !bill && !Facts.any(text, "支付方式", "付款方式", "交易方式");
        if (methodsOnly && unmarked) {
            return;
        }
        boolean oneAmount = (paid == null) != (rest == null);
        if (oneAmount && !exactPair(text, bank, wallet)) {
            return;
        }
        Matcher separators = BETWEEN_METHODS.matcher(text);
        boolean extraMethod = separators.find() && separators.find();
        boolean duplicate = extraMethod || bank.find() || wallet.find();
        boolean unsupported = Facts.any(text, "可用余额", "剩余余额", "钱包余额", "账户余额为", "花呗", "其他银行卡",
            "信用购", "亲情卡", "亲密付", "小荷包", "网商贷");
        if (duplicate || unsupported) {
            return;
        }
        Long total = entry.getCents();
        if (total == null || card.isEmpty()) {
            return;
        }
        boolean missing = paid == null || rest == null;
        if (missing && Facts.tail(card).isEmpty()) {
            return;
        }
        if (!missing && paid + rest != total) {
            return;
        }
        if (paid == null && rest != null) {
            paid = total - rest;
        }
        Funding split = new Funding(card, paid, remainder, "");
        if (!split.validFor(entry)) {
            return;
        }
        entry.setFunding(split);
        entry.setAccount("");
    }

    /**
     * 只列一个分项时，须明确看到两种付款方式和唯一连接符，才可按实付总额算出另一项。
     */
    private static boolean exactPair(String text, Matcher bank, Matcher wallet) {
        boolean bankFirst = bank.start() < wallet.start();
        Matcher first = bankFirst ? bank : wallet;
        Matcher second = bankFirst ? wallet : bank;
        return endsWith(text, first.end(), second.start(), BETWEEN_METHODS)
            && endsWith(text, second.end(), text.length(), METHOD_END);
    }

    /**
     * 扣除明确的分项金额后，字段内只允许连接符或句末标点。
     */
    private static boolean endsWith(String text, int from, int to, Pattern ending) {
        Matcher amount = COMPONENT.matcher(text).region(from, to);
        int start = from;
        if (amount.lookingAt()) {
            if (money(amount) == null) {
                return false;
            }
            start = amount.end();
        }
        return ending.matcher(text).region(start, to).matches();
    }

    private static Long amountAfter(String text, int index) {
        Matcher component = COMPONENT.matcher(text).region(index, text.length());
        return component.lookingAt() ? money(component) : null;
    }

    /**
     * 优先使用优惠后的实付。多个实付金额互相矛盾时，不能改用原价或某个分项。
     */
    private static Long explicitTotal(String text) {
        Matcher total = PAID.matcher(text);
        if (!total.find()) {
            total = TOTAL.matcher(text);
            if (!total.find()) {
                return null;
            }
        }
        Long amount = money(total);
        while (total.find()) {
            if (amount == null || !amount.equals(money(total))) {
                return null;
            }
        }
        return amount;
    }

    /**
     * 有明确拆分的付款与无标识的普通总额提醒可能重复。单凭同额不能静默合并。
     */
    static boolean plainReminder(Entry total, Entry plain) {
        Funding split = total.getFunding();
        if (split == null || split.cents == null) {
            return false;
        }
        if (!total.posted() || !plain.posted()) {
            return false;
        }
        boolean timely = Math.abs(total.getTime() - plain.getTime()) <= REMINDER_WINDOW_MS;
        if (!timely || !total.getCents().equals(plain.getCents())) {
            return false;
        }
        boolean named = Book.hasReference(plain) || !plain.getMerchant().isEmpty() || !plain.getAccount().isEmpty();
        boolean personal = plain.details().hasPersonalDetails() || total.details().hasPersonalDetails();
        if (named || personal) {
            return false;
        }
        if (!plain.needsCategory() || !plain.details().product().isEmpty()) {
            return false;
        }
        return plain.getPlatform().isEmpty() && plain.getDebitId().isEmpty() && !Book.protectedRow(plain);
    }

    static boolean alipayTotal(Entry row) {
        return row.sources().contains(Source.ALIPAY) || row.sources().contains(Source.ALIPAY_BILL)
            || row.sources().contains(Source.ALIPAY_PAGE);
    }

    static boolean bankPart(Entry row) {
        boolean bankSource = row.from(Source.Family.BANK) || row.from(Source.Family.MESSAGE);
        if (!bankSource && !row.sources().contains(Source.WECHAT)) {
            return false;
        }
        if (alipayTotal(row) || Facts.bank(row.getAccount()).isEmpty()) {
            return false;
        }
        return row.getChannel().equals(Source.ALIPAY.label()) || row.getMerchant().contains("支付宝");
    }

    /**
     * 只有完整匹配银行的通道名称时才忽略商户差异，带门店名的摘要仍需核对。
     */
    static boolean gateway(Entry row) {
        return gatewayName(row.getMerchant()) && bankPart(row);
    }

    static boolean gatewayName(String name) {
        return name.equals("支付宝快捷") || name.equals("支付宝快捷支付") || name.equals("支付宝支付")
            || name.equals(Source.ALIPAY.label());
    }

    static boolean eligible(Entry total, Entry part) {
        return !total.separateParts().contains(part.getId()) && possible(total, part);
    }

    static boolean possible(Entry total, Entry part) {
        if (!total.getDebitId().isEmpty() || !part.getDebitId().isEmpty()) {
            return false;
        }
        if (total.getForeign() != null || part.getForeign() != null) {
            return false;
        }
        if (!alipayTotal(total) || !bankPart(part)) {
            return false;
        }
        if (!expense(total) || !expense(part)) {
            return false;
        }
        if (total.getCents() <= part.getCents()) {
            return false;
        }
        if (Math.abs(total.getTime() - part.getTime()) > WINDOW_MS) {
            return false;
        }
        Funding split = total.getFunding();
        if (split != null) {
            return !split.linked() && split.matches(part);
        }
        return Facts.bank(total.getAccount()).isEmpty() && Facts.tail(total.getAccount()).isEmpty();
    }

    private static boolean expense(Entry e) {
        return e.posted() && e.getKind() == Entry.Kind.EXPENSE && e.getCents() != null;
    }

    private boolean matches(Entry part) {
        boolean conflicting = cents != null && !cents.equals(part.getCents());
        if (conflicting || !Facts.bank(card).equals(Facts.bank(part.getAccount()))) {
            return false;
        }
        String left = Facts.tail(card);
        String right = Facts.tail(part.getAccount());
        boolean bothKnown = !left.isEmpty() && !right.isEmpty();
        if (bothKnown && !left.equals(right)) {
            return false;
        }
        boolean credit = card.contains("信用卡") && part.getAccount().contains("储蓄卡");
        boolean debit = card.contains("储蓄卡") && part.getAccount().contains("信用卡");
        return !credit && !debit;
    }

    /**
     * 没有明确分项时，必须能对应相同的卡尾号，且两条提醒足够接近。
     */
    boolean confirmedBy(Entry total, Entry part) {
        String store = total.getMerchant();
        String bankStore = part.getMerchant();
        boolean both = !store.isEmpty() && !bankStore.isEmpty();
        if (both && !gateway(part)) {
            if (!store.contains(bankStore) && !bankStore.contains(store)) {
                return false;
            }
        }
        if (cents != null) {
            return true;
        }
        String tail = Facts.tail(card);
        boolean sameTail = !tail.isEmpty() && tail.equals(Facts.tail(part.getAccount()));
        return sameTail && Math.abs(total.getTime() - part.getTime()) <= CARD_WINDOW_MS;
    }

    static Entry join(Entry total, Entry part, String wallet) {
        if (!possible(total, part)) {
            throw new IllegalArgumentException("不符合组合支付条件");
        }
        Entry result = total.copy();
        result.separateParts().remove(part.getId());
        String account = part.getAccount();
        if (total.getFunding() != null && total.getFunding().card().length() > account.length()) {
            account = total.getFunding().card();
        }
        result.setFunding(new Funding(account, part.getCents(), wallet, part.getId()));
        return result;
    }

    static Entry separate(Entry total, String partId) {
        Entry result = total.copy();
        if (!partId.isEmpty()) {
            result.separateParts().add(partId);
        }
        if (total.getFunding() != null && total.getFunding().partId().equals(partId)) {
            result.setFunding(null);
        }
        return result;
    }

    static void allocate(Map<String, Long> totals, Entry row) {
        Funding split = row.getFunding();
        if (split == null || !split.validFor(row)) {
            String account = row.getAccount();
            if (account.isEmpty()) {
                account = row.getChannel().isEmpty() ? "未指定账户" : row.getChannel() + " · 未知账户";
            }
            totals.merge(account, row.getCents(), Long::sum);
            return;
        }
        if (split.cents == null) {
            totals.merge("组合支付 · 待分摊", row.getCents(), Long::sum);
            return;
        }
        totals.merge(split.card, split.cents, Long::sum);
        totals.merge(split.wallet, row.getCents() - split.cents, Long::sum);
    }

    /**
     * 可见明细按时间倒序排列。只核对同一时间段内的支付宝总额和银行卡动账。
     */
    static List<Pair> candidates(List<Entry> rows) {
        List<Pair> result = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Entry current = rows.get(i);
            if (!expense(current)) {
                continue;
            }
            boolean main = alipayTotal(current);
            if (!main && !bankPart(current)) {
                continue;
            }
            for (int j = i + 1; j < rows.size(); j++) {
                Entry next = rows.get(j);
                if (current.getTime() - next.getTime() > WINDOW_MS) {
                    break;
                }
                Entry total = main ? current : next;
                Entry part = main ? next : current;
                if (eligible(total, part)) {
                    result.add(new Pair(total, part));
                }
            }
        }
        return result;
    }

    static List<Pair> dismissed(Entry total, List<Entry> rows) {
        List<Pair> result = new ArrayList<>();
        for (Entry row : rows) {
            if (total.separateParts().contains(row.getId()) && possible(total, row)) {
                result.add(new Pair(total, row));
            }
        }
        return result;
    }

    static final class Pair {
        /**
         * 支付宝记录的实付总额。
         */
        private final Entry total;

        /**
         * 可能包含在总额中的银行卡扣款。
         */
        private final Entry part;

        private Pair(Entry total, Entry part) {
            this.total = total;
            this.part = part;
        }

        Entry total() {
            return total;
        }

        Entry part() {
            return part;
        }
    }
}

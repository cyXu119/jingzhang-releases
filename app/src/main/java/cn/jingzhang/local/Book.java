package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * 本地合并规则。发布给界面的快照只读，写入时替换整条记录。
 */
final class Book {
    private static final long PAYMENT_WINDOW = 120_000L;
    private static final long STATEMENT_WINDOW = 300_000L;
    private static final long REFUND_WINDOW = 180L * 86_400_000L;
    private static final long SAME_CHANNEL_WINDOW = 12_000L;
    private static final long SAME_ISSUER_WINDOW = 15_000L;
    private static final long NO_AMOUNT_WINDOW = 20_000L;
    private static final long WEAK_MATCH_WINDOW = 45_000L;
    private static final long OVERLAP_WINDOW = 2 * WEAK_MATCH_WINDOW;
    private static final long SIMULTANEOUS = 1_000L;
    private static final long SEPARATE_MOMENTS = 2_000L;
    private static final int MIN_DISTINCT_PAYMENTS = 2;
    private static final int NO_MATCH = -1;
    private static final int AMBIGUOUS = 0;
    private static final int CONFIDENT = 1;
    static final String POSSIBLE_DUPLICATE = "可能是同一笔，请核对";
    private static final String MULTIPLE_MATCHES = "附近有多笔同额记录，请核对";

    private final Map<String, Entry> rows = new LinkedHashMap<>();
    private final Map<String, String> bySignature = new HashMap<>();
    private final NavigableMap<Long, List<Entry>> byTime = new TreeMap<>();
    /**
     * 只根据已经提交的手选分类更新商户记忆。
     */
    private final CategoryHistory history = new CategoryHistory();
    /**
     * 仅使用用户明确保存的商户规则，修改备注不会隐式建立规则。
     */
    private CategoryRules rules = new CategoryRules();
    /**
     * 银行扣款编号到支付总额编号的索引。两条原始记录均保留，展示和统计仅使用总额。
     */
    private final Map<String, String> included = new HashMap<>();
    /**
     * 按原交易维护退款上限和先到账后补原单的凭证。
     */
    private final RefundLedger refunds = new RefundLedger();

    void put(Entry row) {
        Entry previous = rows.put(row.getId(), row);
        history.replace(previous, row);
        if (previous != null) {
            Funding old = previous.getFunding();
            if (old != null && old.linked()) {
                included.remove(old.partId(), previous.getId());
            }
            for (String key : previous.signatures()) {
                bySignature.remove(key, previous.getId());
            }
            if (!previous.getIgnored()) {
                List<Entry> group = byTime.get(previous.getTime());
                group.remove(previous);
                if (group.isEmpty()) {
                    byTime.remove(previous.getTime());
                }
                refunds.update(previous, false);
            }
        }
        for (String key : row.signatures()) {
            // 同一通知位置可能承载多笔交易。只有防重码可以直接定位账目。
            if (!key.startsWith(PaymentParser.NOTICE_KEY)) {
                bySignature.put(key, row.getId());
            }
        }
        if (!row.getIgnored()) {
            Funding split = row.getFunding();
            if (split != null && split.linked()) {
                included.put(split.partId(), row.getId());
            }
            byTime.computeIfAbsent(row.getTime(), unused -> new ArrayList<>()).add(row);
            refunds.update(row, true);
        }
    }

    CategoryRules rules() {
        return rules;
    }

    void setRules(CategoryRules value) {
        rules = value;
    }

    Entry get(String id) {
        return rows.get(id);
    }

    Book fork() {
        Book result = new Book();
        result.setRules(rules);
        rows.values().forEach(result::put);
        return result;
    }

    List<Entry> visible() {
        List<Entry> result = new ArrayList<>();
        for (List<Entry> group : byTime.descendingMap().values()) {
            for (Entry entry : group) {
                if (!included.containsKey(entry.getId())) {
                    result.add(entry);
                }
            }
        }
        return Collections.unmodifiableList(result);
    }

    boolean included(Entry part) {
        return included.containsKey(part.getId());
    }

    /**
     * 在更新后的可见账本上核对同一时段的消费，不让同笔旧快照成为第二个候选。
     */
    Entry delivery(DeliveryHint hint, List<Entry> updates) {
        Map<String, Entry> nearby = new LinkedHashMap<>();
        for (List<Entry> entries : byTime.subMap(hint.start(), true, hint.end(), true).values()) {
            for (Entry entry : entries) {
                if (!included(entry)) {
                    nearby.put(entry.getId(), entry);
                }
            }
        }
        for (Entry entry : updates) {
            nearby.put(entry.getId(), entry);
        }
        for (Entry entry : updates) {
            Funding funding = entry.getFunding();
            if (funding != null && funding.linked()) {
                nearby.remove(funding.partId());
            }
        }
        Entry changed = hint.supplement(nearby.values(), rules);
        if (changed != null) {
            inferFromHistory(changed);
        }
        return changed;
    }

    /**
     * 将新到的付款凭证和已解决的待核对项一起提交。组合支付仍按原有的分项金额单独核实。
     */
    List<Entry> changes(Entry incoming) {
        List<Entry> updates = checkFunding(incoming, paymentChanges(incoming));
        boolean singleUpdate = updates.size() == 1 && updates.get(0) == incoming;
        if (singleUpdate && incoming.sources().size() > 1) {
            updates = recheckSimultaneous(incoming, updates);
        }
        if (!refunds.waiting() || incoming.getKind() != Entry.Kind.EXPENSE) {
            return updates;
        }
        List<Entry> result = new ArrayList<>(updates);
        for (Entry payment : updates) {
            boolean paid = payment.posted() && payment.getKind() == Entry.Kind.EXPENSE;
            if (paid && !included(payment)) {
                refunds.append(this, payment, result);
            }
        }
        return result;
    }

    /**
     * 同一通知更新或相同交易单号会在入账前合并。不同通知且没有标识时，
     * 保留拆分凭证计入收支，普通提醒可由用户核实为另一次独立消费。
     */
    private List<Entry> checkFunding(Entry incoming, List<Entry> updates) {
        if (!walletPayment(incoming)) {
            return updates;
        }
        Entry peer = onlyPeer(incoming, Entry.Kind.EXPENSE);
        if (peer == null || !walletPayment(peer)) {
            return updates;
        }
        Entry total = incoming.getFunding() == null ? peer : incoming;
        Entry plain = incoming == total ? peer : incoming;
        if (!Funding.plainReminder(total, plain)) {
            return updates;
        }
        Entry check = plain.copy();
        check.setReview("可能是组合支付的总额");
        check.setRelated(total.getId());
        if (plain == incoming) {
            return Collections.singletonList(check);
        }
        List<Entry> result = new ArrayList<>(updates);
        result.add(check);
        return result;
    }

    private boolean walletPayment(Entry row) {
        return row.posted() && row.getKind() == Entry.Kind.EXPENSE && !row.getEdited()
            && row.sources().size() == 1 && row.sources().contains(Source.ALIPAY)
            && row.getRelated().isEmpty() && row.getDebitId().isEmpty() && !refunds.hasRefund(row);
    }

    private List<Entry> paymentChanges(Entry incoming) {
        List<Entry> funded = resolveInvestment(incoming);
        if (!funded.isEmpty()) {
            return funded;
        }
        List<Entry> route = paymentRoute(incoming);
        if (!route.isEmpty()) {
            return combineProofs(route);
        }
        if (!incoming.posted() || incoming.getKind() != Entry.Kind.EXPENSE) {
            return Collections.singletonList(incoming);
        }
        Entry pending = resolvedByOrder(incoming);
        if (pending != null) {
            Entry joined = merge(incoming, pending);
            classify(joined);
            return Arrays.asList(joined, removed(pending, true));
        }
        Entry previous = get(incoming.getId());
        if (previous == null && CombinedDebit.detailPage(incoming)) {
            List<Entry> corrected = correctDebit(incoming);
            if (!corrected.isEmpty()) {
                return corrected;
            }
        }
        boolean newPayment = previous == null || previous.awaitingAmount();
        if (newPayment || !previous.sources().containsAll(incoming.sources())) {
            List<Entry> group = debitGroup(incoming, false);
            if (!group.isEmpty()) {
                return CombinedDebit.join(group);
            }
        }
        boolean total = incoming.getFunding() != null;
        if (total && incoming.getFunding().linked()) {
            return Collections.singletonList(incoming);
        }
        if (!total && !Funding.bankPart(incoming)) {
            return Collections.singletonList(incoming);
        }
        if (incoming.getEdited() || included(incoming)) {
            return Collections.singletonList(incoming);
        }
        List<Entry> candidates = partners(incoming, total, "");
        if (candidates.size() != 1) {
            return Collections.singletonList(incoming);
        }
        Entry other = candidates.get(0);
        if (other.getEdited() || !partners(other, !total, incoming.getId()).isEmpty()) {
            return Collections.singletonList(incoming);
        }
        Entry bill = total ? incoming : other;
        Entry part = total ? other : incoming;
        if (part.details().hasPersonalDetails()) {
            return Collections.singletonList(incoming);
        }
        if (!bill.getFunding().confirmedBy(bill, part)) {
            return Collections.singletonList(incoming);
        }
        Entry joined = Funding.join(bill, part, bill.getFunding().wallet());
        List<Entry> result = new ArrayList<>();
        if (!total) {
            result.add(incoming);
        }
        result.add(joined);
        return result;
    }

    /**
     * 用待写入的新凭证和附近的已入账记录核对合并扣款，不在预览时改动索引。
     */
    List<Entry> debitGroup(Entry focus, boolean history) {
        if (!CombinedDebit.candidate(focus, history)) {
            return Collections.emptyList();
        }
        long time = focus.getTime();
        long radius = CombinedDebit.window(history);
        List<Entry> nearby = new ArrayList<>();
        nearby.add(focus);
        for (List<Entry> rows : byTime.subMap(time - radius, true, time + radius, true).values()) {
            for (Entry row : rows) {
                if (!row.getId().equals(focus.getId()) && CombinedDebit.relevant(row)) {
                    nearby.add(row);
                }
            }
        }
        if (nearby.stream().anyMatch(row -> included(row) || refunds.hasRefund(row))) {
            return Collections.emptyList();
        }
        return CombinedDebit.match(nearby, history);
    }

    /**
     * 支付页晚于合计与明细到达时，明确的另一张卡或余额可以推翻之前推断的扣款方式。
     * 只在分开后有唯一且可靠的同笔凭证时重算，整组一次写入，避免多记一笔支付页。
     */
    private List<Entry> correctDebit(Entry page) {
        if (page.getAccount().isEmpty() || protectedRow(page)) {
            return Collections.emptyList();
        }
        Entry peer = onlyPeer(page, Entry.Kind.EXPENSE);
        if (peer == null || peer.getDebitId().isEmpty()) {
            return Collections.emptyList();
        }
        if (!conflictingPayment(peer, page)) {
            return Collections.emptyList();
        }
        Entry bank = get(peer.getDebitId());
        if (bank == null || Math.abs(peer.getTime() - page.getTime()) > SAME_CHANNEL_WINDOW) {
            return Collections.emptyList();
        }
        long time = bank.getTime();
        long span = CombinedDebit.window(true);
        List<Entry> items = new ArrayList<>();
        for (List<Entry> group : byTime.subMap(time - span, true, time + span, true).values()) {
            for (Entry item : group) {
                if (!bank.getId().equals(item.getDebitId())) {
                    continue;
                }
                if (personalEntry(item) || refunds.hasRefund(item)) {
                    return Collections.emptyList();
                }
                items.add(item);
            }
        }
        List<Entry> changes = CombinedDebit.separate(bank, items, false);
        for (int i = 1; i < changes.size(); i++) {
            Entry item = changes.get(i);
            if (peer.getId().equals(item.getId()) && score(item, page) == CONFIDENT) {
                Entry enriched = merge(item, page);
                classify(enriched);
                changes.set(i, enriched);
                return changes;
            }
        }
        return Collections.emptyList();
    }

    /**
     * 最后一条可能是缺金额的通知，也可能是订单或钱包。只在小时间窗口内查看同方向记录。
     */
    private List<Entry> paymentRoute(Entry incoming) {
        if (incoming.getKind() != Entry.Kind.EXPENSE) {
            return Collections.emptyList();
        }
        boolean purchase = incoming.from(Source.Family.ORDER) || incoming.sources().contains(Source.UNION);
        boolean issuer = incoming.awaitingAmount() || incoming.sources().contains(Source.BOCOM_CREDIT);
        if (!purchase && !issuer) {
            return Collections.emptyList();
        }
        long start = incoming.getTime() - OrderEvidence.REVIEW_SPAN;
        long end = incoming.getTime() + OrderEvidence.REVIEW_SPAN;
        List<Entry> nearby = new ArrayList<>();
        nearby.add(incoming);
        for (List<Entry> group : byTime.subMap(start, true, end, true).values()) {
            for (Entry row : group) {
                if (row.getKind() == Entry.Kind.EXPENSE && !row.getId().equals(incoming.getId())) {
                    nearby.add(row);
                }
            }
        }
        List<Entry> paid = OrderEvidence.paidRoute(nearby);
        return paid.isEmpty() ? OrderEvidence.route(nearby, true) : paid;
    }

    /**
     * 仅首条承担金额，后续凭证补全来源、商户和账户。原防重码转移到保留的账目。
     */
    List<Entry> combineProofs(List<Entry> proofs) {
        Entry combined = proofs.get(0);
        List<Entry> changes = new ArrayList<>();
        for (int i = 1; i < proofs.size(); i++) {
            Entry extra = proofs.get(i);
            combined = merge(combined, extra);
            changes.add(removed(extra, true));
        }
        classify(combined);
        changes.add(0, combined);
        return changes;
    }

    /**
     * 先收到订单和银行扣款时，可能暂时无法证明是同一笔。支付凭证到达后重新核对原来的关联。
     * 只收回唯一且未编辑的待核对项，已入账的两笔记录不会在后台相互合并。
     */
    private Entry resolvedByOrder(Entry incoming) {
        Entry before = get(incoming.getId());
        if (before == null || !before.posted()) {
            return null;
        }
        if (before.sources().containsAll(incoming.sources()) || protectedRow(incoming)) {
            return null;
        }
        Entry pending = onlyPeer(incoming, incoming.getKind());
        if (pending == null || !incoming.getId().equals(pending.getRelated())) {
            return null;
        }
        if (!OrderEvidence.complete(incoming, pending) || !canCompare(incoming, pending)) {
            return null;
        }
        return score(incoming, pending) == CONFIDENT ? pending : null;
    }

    /**
     * 普通扣款可能先后补成双来源定投，也可能先被误认为另一笔有商户的消费。
     * 只处理本次新增的证据，已编辑、已退款或者不唯一的记录留在原处。
     */
    private List<Entry> resolveInvestment(Entry incoming) {
        boolean dual = incoming.sources().contains(Source.ALIPAY)
            && (incoming.from(Source.Family.BANK) || incoming.from(Source.Family.MESSAGE));
        boolean expense = dual && incoming.getKind() == Entry.Kind.EXPENSE && !ServiceNotice.present(incoming);
        boolean candidate = incoming.investment() || expense;
        if (!candidate || !freeForInvestment(incoming)) {
            return Collections.emptyList();
        }
        Entry peer = onlyPeer(incoming, expense ? Entry.Kind.TRANSFER : Entry.Kind.EXPENSE);
        if (peer == null || personalEntry(peer)) {
            return Collections.emptyList();
        }
        if (incoming.investment() && ServiceNotice.separatePurchase(incoming, peer)) {
            Entry purchase = peer.copy();
            purchase.setReview("");
            purchase.setRelated("");
            classify(purchase);
            return Arrays.asList(incoming, purchase);
        }
        if (!expense || !peer.investment()) {
            return Collections.emptyList();
        }
        if (!freeForInvestment(peer) || !ServiceNotice.matches(peer, incoming)) {
            return Collections.emptyList();
        }
        return Arrays.asList(ServiceNotice.join(peer, incoming), removed(incoming, true));
    }

    private static boolean personalEntry(Entry row) {
        return protectedRow(row) || row.details().hasPersonalDetails();
    }

    private boolean independent(Entry row) {
        return row.getDebitId().isEmpty() && row.getRelated().isEmpty() && !refunds.hasRefund(row);
    }

    private boolean freeForInvestment(Entry row) {
        return row.posted() && !personalEntry(row) && !included(row) && independent(row);
    }

    private Entry onlyPeer(Entry incoming, Entry.Kind kind) {
        long time = incoming.getTime();
        Entry peer = null;
        NavigableMap<Long, List<Entry>> nearby =
            byTime.subMap(time - PAYMENT_WINDOW, true, time + PAYMENT_WINDOW, true);
        for (List<Entry> group : nearby.values()) {
            for (Entry row : group) {
                if (row.getKind() != kind || row.getId().equals(incoming.getId())) {
                    continue;
                }
                if (!incoming.getCents().equals(row.getCents()) || included(row)) {
                    continue;
                }
                if (peer != null) {
                    return null;
                }
                peer = row;
            }
        }
        return peer;
    }

    private List<Entry> partners(Entry row, boolean total, String excludeId) {
        long at = row.getTime();
        long window = Funding.WINDOW_MS;
        List<Entry> matches = new ArrayList<>();
        for (List<Entry> entries : byTime.subMap(at - window, true, at + window, true).values()) {
            for (Entry item : entries) {
                if (included(item) || excludeId.equals(item.getId())) {
                    continue;
                }
                Entry bill = total ? row : item;
                Entry part = total ? item : row;
                if (bill.getFunding() == null || !Funding.eligible(bill, part)) {
                    continue;
                }
                matches.add(item);
            }
        }
        return matches;
    }

    /**
     * 返回准备写入的新版本。重复投递时没有变化，返回空。
     */
    Entry reconcile(Entry input) {
        Entry result = reconcileEvidence(input);
        if (result != null) {
            boolean automatic = !result.getEdited() && !result.getIgnored();
            if (automatic && result.getRelated().isEmpty()) {
                assignRefund(result);
            }
            classify(result);
        }
        return result;
    }

    private void classify(Entry row) {
        Entry original = get(row.getId());
        if (original != null && Categories.HISTORY.equals(row.details().basis())) {
            if (!original.getMerchant().equals(row.getMerchant())) {
                Categories.assign(row, Facts.OTHER, "");
            }
        }
        rules.apply(row);
        inferFromHistory(row);
    }

    static boolean canFillCategory(Entry row) {
        return row != null && row.needsCategory() && !protectedRow(row) && !row.details().hasPersonalDetails();
    }

    private void inferFromHistory(Entry row) {
        String path = history.suggest(row, rules);
        if (!path.isEmpty()) {
            Categories.assign(row, path, Categories.HISTORY);
        }
    }

    /**
     * 月度整理只在副本上试算，不能在预览前修改历史记录。
     */
    Entry suggestCategory(Entry original) {
        if (!canFillCategory(original)) {
            return null;
        }
        Entry candidate = original.copy();
        classify(candidate);
        if (candidate.needsCategory() || Categories.PLATFORM.equals(candidate.details().basis())) {
            return null;
        }
        return candidate;
    }

    /**
     * 先确定是哪一笔交易，再使用合并后的商户和商品判断分类。
     */
    private Entry reconcileEvidence(Entry input) {
        Entry incoming = input.copy();
        for (String key : incoming.signatures()) {
            String id = bySignature.get(key);
            if (id == null) {
                continue;
            }
            Entry existing = get(id);
            boolean settlement = key.startsWith(PaymentParser.SETTLEMENT_KEY);
            boolean order = key.startsWith(OrderEvidence.ORDER_KEY);
            boolean reference = order || key.startsWith("ref:");
            boolean replay = !settlement && !reference;
            if (existing.getIgnored()) {
                return null;
            }
            boolean newBill = incoming.from(Source.Family.BILL)
                && !existing.sources().containsAll(incoming.sources());
            boolean known = existing.signatures().containsAll(incoming.signatures()) && !newBill;
            if (replay || known) {
                return supplementReplay(existing, incoming);
            }
            boolean correction = settlement || order;
            if (correction && existing.getEdited()) {
                return null;
            }
            boolean methodConflict = conflictingPayment(existing, incoming) || differentParents(existing, incoming);
            if (!methodConflict && !differentAmount(existing, incoming)) {
                return merge(existing, incoming);
            }
            String mismatch = "conflict:" + Facts.stamp(key + "|" + incoming.getCents());
            if (bySignature.containsKey(mismatch)) {
                return null;
            }
            incoming.signatures().remove(key);
            incoming.signatures().add(mismatch);
            String reason = order ? "同一订单的实付金额不同" : "交易单号一致，金额不同";
            if (methodConflict) {
                reason = "交易凭证的原单、账户或渠道不同";
            }
            incoming.setReview(settlement ? "同一银行通知的结算额不一致" : reason);
            incoming.setRelated(id);
            return incoming;
        }
        if (matchable(incoming)) {
            Entry match = find(incoming);
            if (match != null) {
                return match;
            }
        }
        return incoming;
    }

    static boolean conflictingPayment(Entry first, Entry second) {
        if (first.getFunding() != null && first.getFunding().conflictsWith(second.getFunding())) {
            return true;
        }
        if (conflict(first.getChannel(), second.getChannel()) || incompatibleAccounts(first, second)) {
            return true;
        }
        String a = first.getAccount();
        String b = second.getAccount();
        return conflict(Facts.bank(a), Facts.bank(b)) || conflict(Facts.tail(a), Facts.tail(b));
    }

    /**
     * 再次导入原账单可补商品和场景，同一条定投通知展开后可补名称。保留原交易和用户编辑。
     */
    private static Entry supplementReplay(Entry existing, Entry incoming) {
        boolean sameKind = existing.getKind() == incoming.getKind();
        boolean bill = incoming.from(Source.Family.BILL) && sameKind;
        boolean fund = existing.investment() && incoming.investment() && !existing.getEdited();
        boolean receipt = sameKind && incoming.from(Source.Family.RECEIPT) && !protectedRow(existing);
        boolean supported = bill || fund || receipt;
        if (!supported || differentAmount(existing, incoming)) {
            return null;
        }
        boolean otherShop = receipt && differentStores(existing, incoming, sameStore(existing, incoming));
        boolean otherAccount = receipt && conflictingPayment(existing, incoming);
        if (otherAccount || otherShop) {
            return null;
        }
        Entry copy = existing.copy();
        boolean changed = copy.details().supplement(copy, incoming);
        boolean missingShop = copy.getMerchant().isEmpty() && !incoming.getMerchant().isEmpty();
        if (missingShop && !existing.getEdited()) {
            copy.setMerchant(incoming.getMerchant());
            copy.details().copyMerchantSource(incoming.details());
            changed = true;
        }
        return changed ? copy : null;
    }

    /**
     * 总额已退出可见流水后，银行短信和应用通知仍可能先后到达。
     * 只沿明细找到同卡、同额、不同来源的唯一原凭证，防止补发通知再记一次。
     */
    private Entry supplementDebit(Entry incoming) {
        if (!CombinedDebit.candidate(incoming, true) && !CombinedDebit.summaryPage(incoming)) {
            return null;
        }
        long time = incoming.getTime();
        long span = CombinedDebit.window(false) + CombinedDebit.window(true);
        Entry match = null;
        for (List<Entry> entries : byTime.subMap(time - span, true, time + span, true).values()) {
            for (Entry item : entries) {
                if (item.getDebitId().isEmpty()) {
                    continue;
                }
                Entry bank = get(item.getDebitId());
                if (bank == match || !CombinedDebit.sameCard(bank, incoming, CombinedDebit.window(false))) {
                    continue;
                }
                if (score(bank, incoming) == CONFIDENT) {
                    if (match != null) {
                        return null;
                    }
                    match = bank;
                }
            }
        }
        return match == null ? null : merge(match, incoming);
    }

    private static boolean differentParents(Entry first, Entry second) {
        return conflict(PaymentParser.parentPayment(first), PaymentParser.parentPayment(second));
    }

    private static boolean noticeRefresh(Entry saved, Entry incoming) {
        if (!PaymentParser.samePostedNotice(saved, incoming) || differentAmount(saved, incoming)) {
            return false;
        }
        boolean difference = differentPlatforms(saved, incoming) || differentParents(saved, incoming);
        if (conflictingPayment(saved, incoming) || difference) {
            return false;
        }
        boolean distinctReferences = hasReference(saved) && hasReference(incoming);
        if (distinctReferences || OrderEvidence.conflictingNumbers(saved, incoming)) {
            return false;
        }
        String left = Categories.merchantKey(saved.getMerchant());
        String right = Categories.merchantKey(incoming.getMerchant());
        boolean merchantConflict = conflict(left, right) && !gateway(saved) && !gateway(incoming);
        return !merchantConflict && !conflict(saved.details().product(), incoming.details().product());
    }

    private Entry find(Entry incoming) {
        long window = incoming.from(Source.Family.BILL) ? STATEMENT_WINDOW : PAYMENT_WINDOW;
        long time = incoming.getTime();
        int count = 0;
        int reminders = 0;
        Entry reminder = null;
        Entry match = null;
        int strength = NO_MATCH;
        List<Entry> alternatives = null;
        for (List<Entry> group : byTime.subMap(time - window, true, time + window, true).values()) {
            for (Entry candidate : group) {
                if (noticeRefresh(candidate, incoming)) {
                    return merge(candidate, incoming);
                }
                int score = score(candidate, incoming);
                if (score == CONFIDENT && ServiceNotice.matches(candidate, incoming)) {
                    if (included(candidate) || refunds.hasRefund(candidate)) {
                        score = AMBIGUOUS;
                    }
                }
                if (score == NO_MATCH) {
                    continue;
                }
                // 无金额通知不能证明出现第二笔同额消费。只在没有完整凭证时尝试补全它。
                if (candidate.awaitingAmount()) {
                    if (score == CONFIDENT) {
                        reminders++;
                        reminder = candidate;
                    }
                    continue;
                }
                if (count == 1) {
                    alternatives = new ArrayList<>();
                    alternatives.add(match);
                }
                if (alternatives != null) {
                    alternatives.add(candidate);
                }
                count++;
                match = candidate;
                strength = score;
            }
        }
        if (count == 0 && reminders == 0) {
            return supplementDebit(incoming);
        }
        if (count == 0) {
            return reminders == 1 ? merge(reminder, incoming) : null;
        }
        if (alternatives != null) {
            Entry sameMoment = sameMoment(incoming, alternatives);
            if (sameMoment != null) {
                return mergeDebit(sameMoment, incoming);
            }
        }
        if (count == 1 && strength == CONFIDENT) {
            if (ServiceNotice.matches(match, incoming)) {
                return ServiceNotice.join(match, incoming);
            }
            return mergeDebit(match, incoming);
        }
        if (incoming.getCents() == null && incoming.getForeign() == null) {
            return null;
        }
        if (count == 1) {
            Entry reminderPair = issuerReminders(match, incoming);
            if (reminderPair != null) {
                return reminderPair;
            }
            incoming.setRelated(match.getId());
            incoming.setReview(POSSIBLE_DUPLICATE);
        } else {
            incoming.setReview(MULTIPLE_MATCHES);
        }
        return incoming;
    }

    /**
     * 先到的短信可能让两笔同额付款看起来同时发生。补齐付款时刻后，再检查刚才搁置的普通凭证。
     * 每笔只收一张互补凭证，两个候选指向同一笔时整批保留，不在后台合并两笔已入账的支出。
     */
    private List<Entry> recheckSimultaneous(Entry incoming, List<Entry> updates) {
        if (!simpleDebit(incoming)) {
            return updates;
        }
        long time = incoming.getTime();
        List<Entry> paid = new ArrayList<>();
        List<Entry> waiting = new ArrayList<>();
        paid.add(incoming);
        NavigableMap<Long, List<Entry>> nearby =
            byTime.subMap(time - WEAK_MATCH_WINDOW, true, time + WEAK_MATCH_WINDOW, true);
        for (List<Entry> group : nearby.values()) {
            for (Entry row : group) {
                if (incoming.getId().equals(row.getId()) || !incoming.getCents().equals(row.getCents())) {
                    continue;
                }
                if (row.getKind() != Entry.Kind.EXPENSE || !same(incoming.getChannel(), row.getChannel())) {
                    continue;
                }
                if (MULTIPLE_MATCHES.equals(row.getReview()) && row.sources().size() == 1) {
                    Entry proof = row.copy();
                    proof.setReview("");
                    waiting.add(proof);
                } else {
                    paid.add(row);
                }
            }
        }
        boolean ambiguous = waiting.size() > paid.size() || paid.size() < MIN_DISTINCT_PAYMENTS;
        if (waiting.isEmpty() || ambiguous) {
            return updates;
        }
        List<Entry> result = new ArrayList<>(updates);
        Set<String> used = new HashSet<>();
        for (Entry proof : waiting) {
            Entry saved = sameMoment(proof, paid);
            if (saved == null || !used.add(saved.getId())) {
                return updates;
            }
            Entry joined = mergeDebit(saved, proof);
            classify(joined);
            if (saved == incoming) {
                result.set(0, joined);
            } else {
                result.add(joined);
            }
            result.add(removed(proof, true));
        }
        return result;
    }

    /**
     * 同一笔普通扣款以钱包的付款时刻为先，其次为手机银行，最后才用短信送达时刻。
     * 避免迟到的短信改变后续同额支付的先后顺序。跨日和手工时间不做调整。
     */
    private Entry mergeDebit(Entry saved, Entry incoming) {
        Entry result = merge(saved, incoming);
        if (Math.abs(saved.getTime() - incoming.getTime()) > SAME_CHANNEL_WINDOW) {
            return result;
        }
        if (!simpleDebit(saved) || !simpleDebit(incoming)) {
            return result;
        }
        boolean prefer = incoming.from(Source.Family.WALLET)
            || incoming.from(Source.Family.BANK) && !saved.from(Source.Family.BANK);
        boolean sameDate = Ui.local(saved.getTime()).toLocalDate().equals(Ui.local(incoming.getTime()).toLocalDate());
        boolean refineTime = prefer && !saved.from(Source.Family.WALLET);
        if (refineTime && sameDate) {
            result.setTime(incoming.getTime());
            result.details().setTimeBasis(incoming.timeBasis());
        }
        return result;
    }

    /**
     * 短时连续扣款只在同一渠道、同一卡、来源互补且时间唯一时补齐凭证。
     * 只允许普通扣款，不凭时间猜测两家商户、两张卡或两笔订单的归属。
     */
    private Entry sameMoment(Entry incoming, List<Entry> alternatives) {
        if (!simpleDebit(incoming)) {
            return null;
        }
        Entry result = null;
        String account = incoming.getAccount();
        for (Entry row : alternatives) {
            if (!simpleDebit(row) || !same(incoming.getChannel(), row.getChannel())) {
                return null;
            }
            if (conflict(Facts.bank(row.getAccount()), Facts.bank(account))
                || conflict(Facts.tail(row.getAccount()), Facts.tail(account))) {
                return null;
            }
            account = Facts.fullerAccount(account, row.getAccount());
            long gap = Math.abs(row.getTime() - incoming.getTime());
            if (gap <= SIMULTANEOUS) {
                if (result != null || score(row, incoming) != CONFIDENT) {
                    return null;
                }
                result = row;
            } else if (gap < SEPARATE_MOMENTS) {
                return null;
            }
        }
        return Facts.bank(account).isEmpty() || Facts.tail(account).isEmpty() ? null : result;
    }

    private boolean simpleDebit(Entry row) {
        if (!row.posted() || row.getKind() != Entry.Kind.EXPENSE) {
            return false;
        }
        if (personalEntry(row) || included(row)) {
            return false;
        }
        if (!independent(row) || ServiceNotice.present(row)) {
            return false;
        }
        boolean plain = row.needsCategory() && row.getPlatform().isEmpty() && row.details().product().isEmpty();
        boolean generic = Categories.merchantKey(row.getMerchant()).isEmpty() || gateway(row);
        if (!plain || !generic) {
            return false;
        }
        return row.sources().stream().allMatch(source -> source.family() == Source.Family.BANK
            || source.family() == Source.Family.MESSAGE || source.family() == Source.Family.WALLET);
    }

    /**
     * 同一家银行的手机银行和信用卡应用可能同时报送同一扣款。
     * 两者都指向同一订单时，先保留一组待核对凭证，等支付平台提供独立佐证。
     */
    private Entry issuerReminders(Entry order, Entry incoming) {
        if (!order.from(Source.Family.ORDER) || incoming.getKind() != Entry.Kind.EXPENSE) {
            return null;
        }
        if (!incoming.from(Source.Family.BANK) || protectedRow(order)) {
            return null;
        }
        Entry peer = onlyPeer(order, order.getKind());
        if (peer == null || !order.getId().equals(peer.getRelated())) {
            return null;
        }
        if (!POSSIBLE_DUPLICATE.equals(peer.getReview()) || !peer.from(Source.Family.BANK)) {
            return null;
        }
        if (protectedRow(peer) || peer.details().hasPersonalDetails()) {
            return null;
        }
        if (peer.sources().size() != 1 || !sameDebit(peer, incoming)) {
            return null;
        }
        return score(incoming, peer) == CONFIDENT ? merge(peer, incoming) : null;
    }

    private static boolean sameDebit(Entry first, Entry second) {
        if (Math.abs(first.getTime() - second.getTime()) > SAME_ISSUER_WINDOW) {
            return false;
        }
        if (hasReference(first) && hasReference(second)) {
            return false;
        }
        boolean gateways = gateway(first) && gateway(second);
        if (conflict(first.getMerchant(), second.getMerchant()) && !gateways) {
            return false;
        }
        String a = first.getAccount();
        String b = second.getAccount();
        return same(Facts.bank(a), Facts.bank(b)) && same(Facts.tail(a), Facts.tail(b));
    }

    private static boolean differentAmount(Entry a, Entry b) {
        ForeignAmount original = a.getForeign();
        if (original != null || b.getForeign() != null) {
            if (original == null || !original.sameOriginal(b.getForeign())) {
                return true;
            }
            if (a.estimated() || b.estimated()) {
                return false;
            }
        }
        return a.getCents() != null && b.getCents() != null && !a.getCents().equals(b.getCents());
    }

    private static boolean matchable(Entry row) {
        return !row.pending() || row.awaitingRate() || row.awaitingAmount();
    }

    /**
     * 账单把已确认的定投列为支出时，仅在同渠道、同金额、时间相近且无冲突时提醒核对。
     * 不把同金额的其他支付直接算成定投，也不因导入明细重新计入消费。
     */
    static boolean investmentBill(Entry saved, Entry bill) {
        if (!saved.investment() || !saved.posted()) {
            return false;
        }
        if (bill.getKind() != Entry.Kind.EXPENSE || !bill.from(Source.Family.BILL)) {
            return false;
        }
        if (saved.from(Source.Family.BILL) || bill.getFunding() != null) {
            return false;
        }
        if (differentAmount(saved, bill) || !same(saved.getChannel(), bill.getChannel())) {
            return false;
        }
        if (conflictingPayment(saved, bill) || differentPlatforms(saved, bill)) {
            return false;
        }
        if (hasReference(saved) && hasReference(bill)) {
            return false;
        }
        return Math.abs(saved.getTime() - bill.getTime()) <= WEAK_MATCH_WINDOW;
    }

    private static int score(Entry a, Entry b) {
        if (ServiceNotice.present(a) || ServiceNotice.present(b)) {
            if (ServiceNotice.matches(a, b)) {
                boolean locked = protectedRow(a) || !a.getDebitId().isEmpty();
                return locked || a.details().hasPersonalDetails() ? AMBIGUOUS : CONFIDENT;
            }
            if (!b.from(Source.Family.BILL) && !b.from(Source.Family.RECEIPT)) {
                return NO_MATCH;
            }
        }
        if (a.getKind() != b.getKind()) {
            return investmentBill(a, b) ? AMBIGUOUS : NO_MATCH;
        }
        if (!matchable(a)) {
            return NO_MATCH;
        }
        if (differentAmount(a, b) || differentParents(a, b)) {
            return NO_MATCH;
        }
        if (OrderEvidence.conflictingNumbers(a, b)) {
            return NO_MATCH;
        }
        boolean sameSource = !Collections.disjoint(a.sources(), b.sources());
        if (sameSource && !PaymentParser.updatesNotice(a, b)) {
            return NO_MATCH;
        }
        boolean twoOrders = a.from(Source.Family.ORDER) && b.from(Source.Family.ORDER);
        boolean separateOrders = !sameSource || OrderEvidence.numbered(a) && OrderEvidence.numbered(b);
        if (twoOrders && separateOrders) {
            return NO_MATCH;
        }
        if (a.getForeign() != null) {
            return foreignScore(a, b);
        }
        if (a.getCents() == null && b.getCents() == null) {
            return NO_MATCH;
        }
        boolean independentOrders = hasReference(a) && hasReference(b);
        boolean commonChannel = sameSource || same(a.getChannel(), b.getChannel());
        if (independentOrders && commonChannel) {
            return NO_MATCH;
        }
        String cardA = Facts.tail(a.getAccount());
        String cardB = Facts.tail(b.getAccount());
        String bankA = Facts.bank(a.getAccount());
        String bankB = Facts.bank(b.getAccount());
        boolean differentCard = conflict(cardA, cardB) || conflict(bankA, bankB);
        boolean funding = a.getFunding() != null && a.getFunding().conflictsWith(b.getFunding());
        if (differentCard || funding) {
            return NO_MATCH;
        }
        boolean channelConflict = conflict(a.getChannel(), b.getChannel()) || incompatibleAccounts(a, b);
        if (channelConflict || differentPlatforms(a, b)) {
            return NO_MATCH;
        }
        boolean sameBank = same(bankA, bankB);
        boolean sameTail = same(cardA, cardB);
        if (a.getCents() == null || b.getCents() == null) {
            return missingEvidence(a, b, sameBank && sameTail, sameSource);
        }
        int strength = evidence(a, b, sameBank, sameTail);
        boolean order = a.from(Source.Family.ORDER) || b.from(Source.Family.ORDER);
        if (strength == CONFIDENT && order) {
            boolean edited = a.getEdited() || b.getEdited();
            boolean manual = a.from(Source.Family.MANUAL) || b.from(Source.Family.MANUAL);
            if (edited || manual) {
                return AMBIGUOUS;
            }
        }
        return strength;
    }

    /**
     * 金额缺失时要求更强的证据。仅有同一分钟、同一支付渠道或相同平台名均不足以确定订单。
     */
    private static int missingEvidence(Entry a, Entry b, boolean sameCard, boolean update) {
        if (protectedRow(a) || protectedRow(b)) {
            return NO_MATCH;
        }
        boolean independent = hasReference(a) && hasReference(b);
        if (independent || Math.abs(a.getTime() - b.getTime()) > NO_AMOUNT_WINDOW) {
            return NO_MATCH;
        }
        boolean sameStore = sameStore(a, b);
        if (differentStores(a, b, sameStore)) {
            return NO_MATCH;
        }
        if (update || sameCard) {
            return CONFIDENT;
        }
        String shop = Categories.merchantKey(a.getMerchant());
        return same(shop, Categories.merchantKey(b.getMerchant())) ? CONFIDENT : NO_MATCH;
    }

    /**
     * 原币金额相同时还要核对同一发卡行、尾号和时间。不能用估算额去匹配人民币消费。
     */
    private static int foreignScore(Entry a, Entry b) {
        if (hasReference(a) && hasReference(b)) {
            return NO_MATCH;
        }
        String first = a.getAccount();
        String second = b.getAccount();
        if (!same(Facts.bank(first), Facts.bank(second)) || !same(Facts.tail(first), Facts.tail(second))) {
            return NO_MATCH;
        }
        if (incompatibleAccounts(a, b) || conflict(a.getMerchant(), b.getMerchant())) {
            return NO_MATCH;
        }
        return Math.abs(a.getTime() - b.getTime()) <= SAME_ISSUER_WINDOW ? CONFIDENT : NO_MATCH;
    }

    static boolean differentPlatforms(Entry a, Entry b) {
        if (a.sources().contains(Source.ELE) || b.sources().contains(Source.ELE)) {
            if (OrderEvidence.samePlatform(Source.ELE, a.getPlatform())
                && OrderEvidence.samePlatform(Source.ELE, b.getPlatform())) {
                return false;
            }
        }
        if (a.sources().contains(Source.TAO) || b.sources().contains(Source.TAO)) {
            boolean related = Facts.any(a.getPlatform(), "淘宝", "天猫") && Facts.any(b.getPlatform(), "淘宝", "天猫");
            if (related) {
                return false;
            }
        }
        return conflict(a.getPlatform(), b.getPlatform()) && !similar(a.getPlatform(), b.getPlatform());
    }

    private static int evidence(Entry a, Entry b, boolean sameBank, boolean sameTail) {
        long delta = Math.abs(a.getTime() - b.getTime());
        boolean sameStore = sameStore(a, b);
        boolean samePlatform = similar(a.getPlatform(), b.getPlatform());
        boolean sameChannel = same(a.getChannel(), b.getChannel());
        boolean sameCard = sameTail && sameBank;
        boolean bill = b.from(Source.Family.BILL) || a.from(Source.Family.BILL);
        if (!sameChannel && samePaymentFamily(a, b)) {
            return NO_MATCH;
        }
        if (delta <= PAYMENT_WINDOW && orderMatch(a, b)) {
            return CONFIDENT;
        }
        boolean strong = sameStore || sameCard || samePlatform && sameChannel;
        boolean weakSignal = !bill && !strong;
        if (weakSignal && delta > WEAK_MATCH_WINDOW) {
            return NO_MATCH;
        }
        boolean cardPayment = cardEvidence(a, b, sameTail, sameBank, sameChannel);
        if (differentStores(a, b, sameStore)) {
            if (sameChannel && delta <= SAME_CHANNEL_WINDOW) {
                if (deliveryGateway(a, b) || deliveryGateway(b, a)) {
                    return CONFIDENT;
                }
            }
            // 银行常把支付通道写进商户栏。核对卡信息，或在极短时间内同时核实订单、钱包和银行三方凭证。
            boolean gateway = sameChannel && (gateway(a) || gateway(b));
            boolean receipt = OrderEvidence.complete(a, b) && delta <= SAME_CHANNEL_WINDOW;
            boolean corroborated = cardPayment || receipt && !protectedRow(a) && !protectedRow(b);
            return gateway && corroborated ? CONFIDENT : AMBIGUOUS;
        }
        long channelWindow = bill ? WEAK_MATCH_WINDOW : SAME_CHANNEL_WINDOW;
        boolean channelMatch = sameChannel && (sameBank || delta <= channelWindow);
        boolean reliable = strong || cardPayment;
        if (reliable || channelMatch) {
            return CONFIDENT;
        }
        boolean commonSource = samePlatform || sameBank;
        return commonSource && delta <= SAME_ISSUER_WINDOW ? CONFIDENT : AMBIGUOUS;
    }

    private static boolean orderMatch(Entry a, Entry b) {
        if (a.getKind() != Entry.Kind.EXPENSE || a.getCents() <= 0) {
            return false;
        }
        if (protectedRow(a) || protectedRow(b)) {
            return false;
        }
        if (hasReference(a) && hasReference(b)) {
            return false;
        }
        return OrderEvidence.supports(a, b);
    }

    /**
     * 金额、方向和卡信息已通过冲突检查后，还要有相同尾号，或相同银行及支付渠道。
     */
    private static boolean cardEvidence(Entry a, Entry b, boolean sameTail, boolean sameBank, boolean sameChannel) {
        if (Math.abs(a.getTime() - b.getTime()) > SAME_ISSUER_WINDOW) {
            return false;
        }
        boolean card = sameTail || sameBank && sameChannel;
        if (!card) {
            return false;
        }
        return bankAndReceipt(a, b) || bankAndReceipt(b, a);
    }

    /**
     * 银行凭证与支付平台凭证可互相佐证。手工记录、组合支付分项和独立交易单不参与这条补充规则。
     */
    private static boolean bankAndReceipt(Entry bank, Entry payment) {
        boolean card = bank.from(Source.Family.BANK) || bank.from(Source.Family.MESSAGE);
        if (!card || bank.getKind() != Entry.Kind.EXPENSE) {
            return false;
        }
        if (protectedRow(bank) || protectedRow(payment)) {
            return false;
        }
        boolean platform = payment.from(Source.Family.WALLET) || payment.from(Source.Family.BILL)
            || payment.from(Source.Family.RECEIPT) || payment.from(Source.Family.ORDER);
        boolean independent = hasReference(bank) && hasReference(payment);
        return platform && !independent;
    }

    /**
     * 只识别银行明确使用的通道全称，摘要中带有其他商户信息时不放宽核对。
     */
    private static boolean gateway(Entry row) {
        if (Funding.gateway(row)) {
            return true;
        }
        boolean bank = row.from(Source.Family.BANK) || row.from(Source.Family.MESSAGE);
        boolean alipay = bank && Source.ALIPAY.label().equals(row.getChannel());
        if (alipay && Funding.gatewayName(row.getMerchant())) {
            return true;
        }
        if (!bank || !Source.WECHAT.label().equals(row.getChannel())) {
            return false;
        }
        return switch (row.getMerchant()) {
            case "财付通", "财付通快捷", "财付通快捷支付", "微信支付", "微信支付快捷", "微信支付快捷支付",
                "微信快捷", "微信快捷支付" -> true;
            default -> false;
        };
    }

    /**
     * 配送补充的店名与银行通道名不能构成商户冲突，仍须满足原先的同渠道短时限。
     */
    private static boolean deliveryGateway(Entry purchase, Entry bank) {
        boolean detail = !purchase.details().deliveryBasis().isEmpty() && gateway(bank);
        boolean wallet = purchase.from(Source.Family.WALLET) || purchase.from(Source.Family.RECEIPT);
        boolean eligible = !protectedRow(purchase) && !protectedRow(bank);
        boolean bankKnown = purchase.from(Source.Family.BANK) || purchase.from(Source.Family.MESSAGE);
        return detail && wallet && eligible && !bankKnown;
    }

    private static boolean samePaymentFamily(Entry a, Entry b) {
        boolean wallets = a.from(Source.Family.WALLET) && b.from(Source.Family.WALLET);
        boolean bills = a.from(Source.Family.BILL) && b.from(Source.Family.BILL);
        return wallets || bills;
    }

    /**
     * 订单和扣款经常只差一个通道前缀，分店后缀却可能代表不同商家。
     */
    private static boolean sameStore(Entry a, Entry b) {
        if (a.from(Source.Family.ORDER) || b.from(Source.Family.ORDER)) {
            return same(OrderEvidence.shop(a), OrderEvidence.shop(b));
        }
        return similar(a.getMerchant(), b.getMerchant());
    }

    private static boolean differentStores(Entry a, Entry b, boolean sameStore) {
        if (sameStore || !conflict(a.getMerchant(), b.getMerchant())) {
            return false;
        }
        return !same(a.getMerchant(), a.getPlatform()) && !same(b.getMerchant(), b.getPlatform());
    }

    static boolean differentCardTypes(String x, String y) {
        return x.contains("信用卡") && y.contains("储蓄卡")
            || x.contains("储蓄卡") && y.contains("信用卡");
    }

    private static boolean incompatibleAccounts(Entry a, Entry b) {
        String x = a.getAccount();
        String y = b.getAccount();
        boolean debitCredit = differentCardTypes(x, y);
        boolean storedValue = Facts.any(x, "零钱", "余额", "花呗", "白条", "月付")
            || Facts.any(y, "零钱", "余额", "花呗", "白条", "月付");
        return debitCredit || storedValue && conflict(x, y);
    }

    static boolean hasReference(Entry entry) {
        for (String key : entry.signatures()) {
            if (key.startsWith("ref:")) {
                return true;
            }
        }
        return false;
    }

    static boolean same(String a, String b) {
        return !a.isEmpty() && a.equals(b);
    }

    private static boolean conflict(String a, String b) {
        return !a.isEmpty() && !b.isEmpty() && !a.equals(b);
    }

    private static boolean similar(String a, String b) {
        return a.length() >= 2 && b.length() >= 2 && (a.contains(b) || b.contains(a));
    }

    /**
     * 只列出旧账中已指向同额凭证的一对一候选。按用户看到的顺序展示，交叉关联的记录逐笔处理。
     */
    static Map<Entry, Entry> reviewPairs(List<Entry> entries) {
        Map<String, Entry> requested = new LinkedHashMap<>();
        Set<String> shared = new HashSet<>();
        for (Entry entry : entries) {
            if (entry.needsReview() && !entry.getRelated().isEmpty()) {
                if (requested.put(entry.getRelated(), entry) != null) {
                    shared.add(entry.getRelated());
                }
            }
        }
        if (requested.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Entry> originals = uniqueOriginals(entries, requested.keySet(), shared);
        Map<Entry, Entry> pairs = new LinkedHashMap<>();
        for (Entry pending : requested.values()) {
            Entry original = originals.get(pending.getRelated());
            if (original != null && canCompare(original, pending)) {
                pairs.put(pending, original);
            }
        }
        return pairs;
    }

    /**
     * 可见账目按时间倒序。两笔同方向、同金额的原单若可能同时落入核对窗口，就不提供批量合并。
     */
    private static Map<String, Entry> uniqueOriginals(List<Entry> entries, Set<String> requested, Set<String> shared) {
        Map<String, Entry> originals = new HashMap<>();
        Map<Long, Entry> recent = new HashMap<>();
        for (Entry row : entries) {
            long signed = row.expense();
            if (signed == 0) {
                continue;
            }
            Entry other = recent.put(signed, row);
            if (other != null && Math.abs(other.getTime() - row.getTime()) <= OVERLAP_WINDOW) {
                shared.add(row.getId());
                shared.add(other.getId());
            }
            if (requested.contains(row.getId())) {
                originals.put(row.getId(), row);
            }
        }
        originals.keySet().removeAll(shared);
        return originals;
    }

    /**
     * 批量对照时只为可按新版规则确认的银行卡凭证提供快速勾选。弱线索仍需用户逐组选择。
     */
    static boolean supportedByCard(Entry original, Entry pending) {
        if (!canCompare(original, pending) || score(original, pending) != CONFIDENT) {
            return false;
        }
        String a = original.getAccount();
        String b = pending.getAccount();
        return cardEvidence(original, pending, same(Facts.tail(a), Facts.tail(b)), same(Facts.bank(a), Facts.bank(b)),
            same(original.getChannel(), pending.getChannel()));
    }

    static boolean supportedByOrder(Entry original, Entry pending) {
        if (original.from(Source.Family.ORDER) == pending.from(Source.Family.ORDER)) {
            return false;
        }
        return canCompare(original, pending) && orderMatch(original, pending);
    }

    /**
     * 仅在同额、同渠道并已一对一关联的待核对项中展示。没有卡片佐证时仍须逐组确认。
     */
    static boolean pageEvidence(Entry recorded, Entry pending) {
        Entry page = recorded.from(Source.Family.BANK) ? pending : recorded;
        Entry bank = page == recorded ? pending : recorded;
        if (!Funding.gateway(bank) || !bank.from(Source.Family.BANK)) {
            return false;
        }
        if (!page.sources().contains(Source.ALIPAY_PAGE) || page.sources().size() != 1) {
            return false;
        }
        boolean alipay = Source.ALIPAY.label().equals(bank.getChannel()) && bank.getChannel().equals(page.getChannel());
        return alipay && !Categories.merchantKey(page.getMerchant()).isEmpty();
    }

    /**
     * 批量核对保留已有金额和时间，排除不同门店、组合支付、外币、人工记录和已编辑的交易。
     */
    static boolean canCompare(Entry original, Entry pending) {
        if (!POSSIBLE_DUPLICATE.equals(pending.getReview()) || !original.getCents().equals(pending.getCents())) {
            return false;
        }
        if (original.getKind() != Entry.Kind.EXPENSE && original.getKind() != Entry.Kind.REFUND) {
            return false;
        }
        if (protectedRow(original) || protectedRow(pending)) {
            return false;
        }
        if (pending.details().hasPersonalDetails()) {
            return false;
        }
        if (Math.abs(original.getTime() - pending.getTime()) > WEAK_MATCH_WINDOW) {
            return false;
        }
        if (hasReference(original) && hasReference(pending)) {
            return false;
        }
        int strength = score(original, pending);
        if (strength == NO_MATCH) {
            return false;
        }
        if (strength == CONFIDENT || pageEvidence(original, pending)) {
            return true;
        }
        return !differentStores(original, pending, sameStore(original, pending));
    }

    static boolean protectedRow(Entry row) {
        return row.getEdited() || row.getForeign() != null || row.from(Source.Family.MANUAL)
            || row.getFunding() != null || !row.separateParts().isEmpty();
    }

    /**
     * 在写入线程复查整个选择。任何一个候选已变动就不写入，避免部分成功后用户重复操作。
     */
    List<Entry> confirmPairs(Map<Entry, Entry> selected) {
        Map<Entry, Entry> available = reviewPairs(visible());
        List<Entry> changes = new ArrayList<>();
        for (Map.Entry<Entry, Entry> pair : selected.entrySet()) {
            Entry pending = pair.getKey();
            Entry original = pair.getValue();
            if (original == null || available.get(pending) != original) {
                return Collections.emptyList();
            }
            Entry combined = merge(original, pending);
            combined.setTime(original.getTime());
            combined.details().setTimeBasis(original.timeBasis());
            classify(combined);
            combined.setEdited(true);
            changes.add(combined);
            changes.add(removed(pending, true));
        }
        return changes;
    }

    /**
     * 合并时由保留的记录接收所有防重码。单独忽略时防重码仍留在原编号下。
     */
    static Entry removed(Entry row, boolean merged) {
        Entry removed = new Entry();
        removed.setId(row.getId());
        removed.setTime(0L);
        removed.setIgnored(true);
        if (!merged) {
            removed.signatures().addAll(row.signatures());
        }
        return removed;
    }

    static Entry merge(Entry first, Entry extra) {
        Entry result = first.copy();
        if (OrderEvidence.verifiedCard(first, extra)) {
            result.details().setCardNoticeTime(extra.getTime());
        }
        result.details().setTimeBasis(first.timeBasis());
        result.sources().addAll(extra.sources());
        result.signatures().addAll(extra.signatures());
        boolean replaceEstimate = result.estimated() && !extra.estimated();
        boolean fill = result.getCents() == null || replaceEstimate;
        if (fill && extra.getCents() != null) {
            result.setCents(extra.getCents());
            result.setReview(extra.getReview());
            result.setForeign(extra.getForeign());
        }
        result.details().supplement(result, extra);
        if (result.getEdited()) {
            boolean fillShop = result.getMerchant().isEmpty() && !extra.getMerchant().isEmpty();
            if (fillShop && !PurchaseDetails.USER.equals(result.details().merchantSource())) {
                result.setMerchant(extra.getMerchant());
                result.details().copyMerchantSource(extra.details());
            }
            return result;
        }
        Funding existing = result.getFunding();
        boolean unallocated = existing == null || existing.cents() == null;
        boolean canAllocate = unallocated && result.getDebitId().isEmpty();
        if (canAllocate && extra.getFunding() != null) {
            result.setFunding(extra.getFunding());
        }
        boolean betterShop = extra.from(Source.Family.ORDER)
            || extra.from(Source.Family.BILL) && !first.from(Source.Family.ORDER);
        boolean unknownShop = result.getMerchant().isEmpty() || result.getMerchant().equals(result.getPlatform())
            || gateway(first) || Categories.merchantKey(result.getMerchant()).isEmpty();
        boolean receipt = extra.sources().contains(Source.WECHAT_DETAIL) || extra.sources().contains(Source.WECHAT);
        boolean confirmed = receipt && !extra.pending() && extra.getKind() == Entry.Kind.TRANSFER
            && WechatReceipt.SENT_TRANSFER.equals(result.getMerchant())
            && WechatReceipt.TRANSFER_NAME.equals(extra.getMerchant());
        boolean specific = !Categories.merchantKey(extra.getMerchant()).isEmpty();
        boolean keepPlatform = !result.getPlatform().isEmpty() && result.getMerchant().equals(result.getPlatform())
            && !specific && !extra.getMerchant().equals(extra.getPlatform());
        boolean enrich = unknownShop && !keepPlatform || betterShop && specific || confirmed;
        if (enrich && !extra.getMerchant().isEmpty()) {
            result.setMerchant(extra.getMerchant());
            result.details().copyMerchantSource(extra.details());
        }
        if (extra.getPlatform().length() > result.getPlatform().length()) {
            result.setPlatform(extra.getPlatform());
        }
        if (result.getChannel().isEmpty()) {
            result.setChannel(extra.getChannel());
        }
        result.setAccount(Facts.fullerAccount(first.getAccount(), extra.getAccount()));
        CombinedDebit.preserveAccount(result, first, extra);
        boolean refine = betterShop || Facts.OTHER.equals(result.getCategory());
        boolean canRefine = refine && Categories.applicable(result);
        if (canRefine && !Facts.OTHER.equals(extra.getCategory())) {
            Categories.assign(result, Categories.path(extra), extra.details().basis());
        }
        if (extra.from(Source.Family.BILL)) {
            result.setTime(extra.getTime());
            result.details().setTimeBasis(PurchaseDetails.BILL_TIME);
        }
        return result;
    }

    /**
     * 只为唯一匹配且累计未超出实付的退款关联原单。
     */
    private void assignRefund(Entry incoming) {
        if (!RefundLedger.eligible(incoming)) {
            return;
        }
        String parent = PaymentParser.possiblePayment(incoming);
        Entry payment = parent.isEmpty() ? null : get(bySignature.get(parent));
        boolean posted = payment != null && payment.posted();
        if (posted && !included(payment)) {
            refunds.checkOriginal(payment, incoming);
            return;
        }
        if (!PaymentParser.parentPayment(incoming).isEmpty()) {
            return;
        }
        long time = incoming.getTime();
        Entry original = null;
        for (List<Entry> group : byTime.subMap(time - REFUND_WINDOW, true, time, true).values()) {
            for (Entry order : group) {
                if (!included(order) && refunds.canRefund(order, incoming)) {
                    if (original != null) {
                        return;
                    }
                    original = order;
                }
            }
        }
        if (original != null) {
            RefundLedger.linkRefund(incoming, original);
        }
    }
}

package cn.jingzhang.local;

import android.app.Application;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 进程内唯一的账本写入入口。只有数据库提交成功后才更新界面快照。
 */
public final class LedgerApp extends Application {
    /**
     * 编辑页和备注页仅在保存成功后关闭。
     */
    static final String SAVED = "已保存";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CaptureStatus capture = new CaptureStatus();
    /**
     * 配送线索只在工作线程中短暂停留。
     */
    private final DeliveryInbox deliveries = new DeliveryInbox();
    /**
     * 主线程只负责计时，读取和修改账目仍串行执行。
     */
    private final Runnable checkDeliveries = () -> worker.execute(this::settleDeliveries);
    private Options options;
    /**
     * 待核对提醒与常驻守护分开控制。
     */
    private ReviewAlerts alerts;
    /**
     * 可选的快捷分类与待核对提醒独立，分类永远不影响入账。
     */
    private CategoryAlerts categoryAlerts;

    private ExchangeRates rates;

    /**
     * 首次打开界面时再初始化应用更新，后台记账不触发查询。
     */
    private AppUpdates updates;

    private Vault vault;
    private Book book;
    private long revision;
    /**
     * 仅账本工作线程访问，最多保存上一次整理。
     */
    private Map<String, Entry> undo = Collections.emptyMap();
    private volatile List<Entry> snapshot = Collections.emptyList();
    /**
     * 供界面使用的规则快照。保存时核对版本，避免覆盖刚刚修改的规则。
     */
    private volatile CategoryRules rules = new CategoryRules();
    private volatile boolean ready;
    private volatile boolean error;
    private Runnable listener;

    @Override
    public void onCreate() {
        super.onCreate();
        options = new Options(this);
        alerts = new ReviewAlerts(this, worker, main);
        categoryAlerts = new CategoryAlerts(this);
        rates = new ExchangeRates(this, worker);
        vault = new Vault(this);
        load();
    }

    void load() {
        worker.execute(() -> {
            try {
                book = vault.open();
                undo = vault.readUndo();
                rules = book.rules();
                revision++;
                snapshot = book.visible();
                error = false;
                ready = true;
            } catch (GeneralSecurityException | IOException | JSONException | RuntimeException unavailable) {
                error = true;
                ready = false;
            }
            if (ready()) {
                alerts.loaded(snapshot);
                categoryAlerts.refresh();
            }
            refresh();
            rates.load();
            rates.request(false);
        });
    }

    ExchangeRates rates() {
        return rates;
    }

    /**
     * 更新界面与系统回执共用同一份主线程状态。
     */
    AppUpdates updates() {
        if (updates == null) {
            updates = new AppUpdates(this);
        }
        return updates;
    }

    /**
     * 下载完成时重新读取当前账本，用户已修订、删除或已换算的记录不再修改。
     */
    void convertWaiting(RateTable table) {
        if (!ready()) {
            return;
        }
        List<Entry> changes = new ArrayList<>();
        for (Entry entry : snapshot) {
            if (entry.awaitingRate()) {
                Entry copy = entry.copy();
                if (table.apply(copy)) {
                    changes.add(copy);
                }
            }
        }
        if (!changes.isEmpty()) {
            save(changes);
        }
    }

    Options options() {
        return options;
    }

    ReviewAlerts alerts() {
        return alerts;
    }

    CategoryAlerts categoryAlerts() {
        return categoryAlerts;
    }

    void refreshCategoryAlerts() {
        worker.execute(categoryAlerts::refresh);
    }

    /**
     * 与自动识别共用串行队列，较晚的按钮不能覆盖已经补全的分类。
     */
    void chooseCategory(String id, String token, int index, Runnable done) {
        worker.execute(() -> {
            try {
                Entry chosen = categoryAlerts.choose(id, token, index);
                if (chosen != null && !save(Collections.singletonList(chosen))) {
                    Log.w("Ledger", "快捷分类未能保存");
                }
            } catch (RuntimeException unavailable) {
                Log.w("Ledger", "快捷分类操作已失效");
            } finally {
                done.run();
            }
        });
    }

    CaptureStatus capture() {
        return capture;
    }

    List<Entry> entries() {
        return snapshot;
    }

    boolean ready() {
        return ready && !error;
    }

    boolean failed() {
        return error;
    }

    void observe(Runnable render) {
        listener = render;
    }

    void refresh() {
        main.post(() -> {
            if (listener != null) {
                listener.run();
            }
        });
    }

    void notice(Source source, String title, String body, long time, String key) {
        worker.execute(() -> {
            if (!ready() || !authorized(source, time)) {
                return;
            }
            if (source.family() == Source.Family.ORDER) {
                String text = Facts.tidy(title + " " + body);
                if (PaymentParser.deliveryUpdate(source, text)) {
                    delivery(source, text, time, key);
                    return;
                }
            }
            Entry parsed = PaymentParser.parse(source, title, body, time, key);
            if (parsed == null) {
                capture.observe(source, time, body.isEmpty() ? "无可读正文" : "未匹配交易规则");
                return;
            }
            rates.useCache(parsed);
            Entry row = book.reconcile(parsed);
            if (row == null) {
                capture.observe(source, time, "已处理过");
                return;
            }
            if (!authorized(source, time)) {
                return;
            }
            List<Entry> changes = recordPayment(row);
            if (!changes.isEmpty()) {
                String status = noticeOutcome(row, changes);
                capture.observe(source, time, row.awaitingRate() ? "已记外币" : status);
                if (row.awaitingRate()) {
                    rates.request(false);
                }
            } else {
                capture.observe(source, time, "保存失败");
            }
        });
    }

    private boolean authorized(Source source, long time) {
        return options.accepts(source, time) && options.access();
    }

    private void delivery(Source source, String text, long time, String key) {
        DeliveryHint hint = DeliveryHint.parse(source, text, time, key);
        if (hint == null || !authorized(source, time)) {
            capture.observe(source, time, "配送进度，未单独入账");
            return;
        }
        expireDeliveries();
        Entry update = deliveries.receive(book, hint, System.currentTimeMillis());
        if (update == null) {
            capture.observe(source, time, CaptureStatus.DELIVERY_RECEIVED);
            scheduleDeliveries();
            main.postDelayed(() -> worker.execute(this::expireDeliveries), DeliveryHint.WINDOW);
        } else if (authorized(source, time)) {
            boolean saved = save(Collections.singletonList(update));
            capture.observe(source, time, saved ? "已为原付款补充商户" : "保存失败");
        }
    }

    private void scheduleDeliveries() {
        main.removeCallbacks(checkDeliveries);
        if (deliveries.waiting()) {
            main.postDelayed(checkDeliveries, DeliveryInbox.SETTLE_DELAY);
        }
    }

    private void settleDeliveries() {
        expireDeliveries();
        if (!ready() || !options.access()) {
            deliveries.clear();
            return;
        }
        List<DeliveryHint> applied = new ArrayList<>();
        List<Entry> changes = deliveries.settle(book, applied);
        if (!changes.isEmpty()) {
            reportDeliveries(applied, save(changes));
        }
    }

    private void expireDeliveries() {
        deliveries.expire(System.currentTimeMillis(), options::accepts);
    }

    private void reportDeliveries(List<DeliveryHint> applied, boolean saved) {
        for (DeliveryHint hint : applied) {
            capture.observe(hint.source(), hint.time(), saved ? "已为原付款补充商户" : "保存失败");
        }
    }

    private List<Entry> recordPayment(Entry row) {
        List<DeliveryHint> applied = new ArrayList<>();
        List<Entry> changes = paymentChanges(row, applied);
        boolean saved = savePayment(changes);
        reportDeliveries(applied, saved);
        return saved ? changes : Collections.emptyList();
    }

    private List<Entry> paymentChanges(Entry row, List<DeliveryHint> applied) {
        if (!deliveries.waiting()) {
            return book.changes(row);
        }
        expireDeliveries();
        if (!options.access()) {
            deliveries.clear();
            return book.changes(row);
        }
        List<Entry> changes = deliveries.changes(book, row, applied);
        scheduleDeliveries();
        return changes;
    }

    /**
     * 只有新采集的付款才安排提醒。导入、整理、修改旧账及服务重连时的历史记录不会打扰用户。
     */
    private boolean savePayment(List<Entry> changes) {
        if (!options.categoryAlerts()) {
            return save(changes);
        }
        List<String> added = new ArrayList<>();
        for (Entry row : changes) {
            Entry before = book.get(row.getId());
            if (before != null && !before.awaitingAmount()) {
                continue;
            }
            if (CategoryAlerts.eligible(row) && CategoryAlerts.recent(row)) {
                added.add(row.getId());
            }
        }
        if (!save(changes)) {
            return false;
        }
        for (String id : added) {
            main.postDelayed(() -> worker.execute(() -> categoryAlerts.show(id)), CategoryAlerts.DELAY);
        }
        return true;
    }

    private static String noticeOutcome(Entry incoming, List<Entry> changes) {
        if (changes.stream().anyMatch(Entry::getIgnored)) {
            return "凭证已合并";
        }
        return incoming.awaitingAmount() ? "待补金额" : pageOutcome(incoming);
    }

    /**
     * 页面只提供临时文字，持久化仍走与银行通知相同的合并与加密写入流程。
     */
    void paymentPage(List<String> labels, WechatReceipt.Page page, long time, WechatVisit visit, boolean shared) {
        long observed = android.os.SystemClock.uptimeMillis();
        worker.execute(() -> {
            if (!ready() || !WechatPageService.authorized(options, time)) {
                return;
            }
            Entry parsed = visit.read(labels, page, time, observed, shared);
            if (parsed == null) {
                capture.observe(Source.WECHAT_PAGE, time, visit.skipped(labels, page, time));
                return;
            }
            if (parsed.getTime() < options.pageStart()) {
                capture.observe(Source.WECHAT_PAGE, time, "早于启用时间，已跳过");
                return;
            }
            Entry row = book.reconcile(parsed);
            if (row == null) {
                capture.observe(Source.WECHAT_PAGE, time, "已处理过");
                return;
            }
            if (WechatPageService.authorized(options, time)) {
                boolean saved = !recordPayment(row).isEmpty();
                capture.observe(Source.WECHAT_PAGE, time, saved ? pageOutcome(row) : "保存失败");
            }
        });
    }

    /**
     * 支付宝付款结果和通知共用一条账本写入队列。排队期间关闭识别时丢弃待处理的页面。
     */
    void alipayPage(List<String> labels, long time, AlipayVisit visit) {
        long observed = android.os.SystemClock.uptimeMillis();
        worker.execute(() -> {
            if (!ready() || visit.finished()) {
                return;
            }
            if (!AlipayPageService.authorized(options, time)) {
                return;
            }
            Entry parsed = visit.read(labels, time, observed);
            if (parsed == null) {
                capture.observe(Source.ALIPAY_PAGE, time, visit.skipped());
                return;
            }
            Entry row = book.reconcile(parsed);
            if (!AlipayPageService.authorized(options, time)) {
                return;
            }
            visit.finish();
            if (row == null) {
                capture.observe(Source.ALIPAY_PAGE, time, "已处理过");
                return;
            }
            boolean saved = !recordPayment(row).isEmpty();
            capture.observe(Source.ALIPAY_PAGE, time, saved ? pageOutcome(row) : "保存失败");
        });
    }

    private static String pageOutcome(Entry row) {
        if (row.pending()) {
            return "待核对";
        }
        if (row.getKind() == Entry.Kind.TRANSFER) {
            if (row.investment()) {
                return "已记基金定投";
            }
            return WechatReceipt.SENT_TRANSFER.equals(row.getMerchant()) ? "已记转账 · 发出时待收款" : "已记转账";
        }
        if (row.getKind() == Entry.Kind.EXPENSE && Facts.GIFT.equals(row.getCategory())) {
            return "已记红包支出";
        }
        return "已入账";
    }

    private boolean outdated(Entry entry) {
        if (entry == null) {
            return false;
        }
        return book.get(entry.getId()) != entry || book.included(entry);
    }

    CategoryRules rules() {
        return rules;
    }

    /**
     * 一并保存本笔和可选的商户记忆，普通备注编辑不会建立记忆。
     */
    void edit(Entry before, Entry after, boolean remember, Consumer<String> callback) {
        worker.execute(() -> {
            if (!ready() || outdated(before)) {
                respond(callback, "账目已更新，请重新打开");
                return;
            }
            if (CombinedDebit.termsChanged(before, after)) {
                respond(callback, "请先在账目详情中分开银行扣款");
                return;
            }
            CategoryRules next = null;
            if (remember) {
                next = rules.copy();
                if (!next.remember(after.getMerchant(), Categories.path(after))) {
                    respond(callback, "请填写具体商户后再记住分类");
                    return;
                }
            }
            boolean ok = save(Collections.singletonList(after), next);
            respond(callback, ok ? SAVED : "未能保存，请重试");
        });
    }

    /**
     * 提交用户核对过的批量分类或规则变更。任一笔已被更新时整次取消。
     */
    void organize(CategoryRules before, CategoryRules next, List<Entry> targets, String path,
        Consumer<String> callback) {
        worker.execute(() -> {
            if (!ready() || rules != before) {
                respond(callback, "分类已变化，请重新打开");
                return;
            }
            List<Entry> changes = new ArrayList<>();
            for (Entry target : targets) {
                if (outdated(target) || path.isEmpty()) {
                    respond(callback, "账目已更新，请重新核对");
                    return;
                }
                Entry changed = target.copy();
                Categories.assign(changed, path, PurchaseDetails.USER);
                changes.add(changed);
            }
            String result = targets.isEmpty() ? "分类设置已保存" : "已更新 " + changes.size() + " 笔分类";
            respond(callback, save(changes, next) ? result : "保存失败，请重试");
        });
    }

    void combine(Funding.Pair pair, String wallet, Consumer<String> callback) {
        worker.execute(() -> {
            Entry total = pair.total();
            Entry part = pair.part();
            if (!ready() || !canResolve(total, part)) {
                respond(callback, "账目已更新，请重新核对");
                return;
            }
            if (book.included(part) || !Funding.possible(total, part)) {
                respond(callback, "此扣款已核对，请刷新账本");
                return;
            }
            Entry after = wallet == null ? Funding.separate(total, part.getId()) : Funding.join(total, part, wallet);
            String message = wallet == null ? "已分开记账" : "已合为一笔，银行卡部分不再重复计入";
            respond(callback, save(Collections.singletonList(after)) ? message : "暂时无法保存");
        });
    }

    void undoFunding(Entry total, Consumer<String> callback) {
        worker.execute(() -> {
            boolean stale = !ready() || outdated(total);
            if (stale || total.getFunding() == null) {
                respond(callback, "账目已更新，请重新打开");
                return;
            }
            Funding split = total.getFunding();
            Entry after = Funding.separate(total, split.partId());
            String message = split.linked() ? "已恢复为两笔独立记录" : "已取消分摊";
            respond(callback, save(Collections.singletonList(after)) ? message : "暂时无法保存");
        });
    }

    /**
     * 所有明细必须仍是预览时的版本，避免用户确认期间覆盖新的凭证。
     */
    void separateDebit(List<Entry> items, Consumer<String> callback) {
        worker.execute(() -> {
            boolean available = ready() && !items.isEmpty();
            if (!available || items.stream().anyMatch(this::outdated)) {
                respond(callback, "账目已更新，请重新打开");
                return;
            }
            Entry bank = book.get(items.get(0).getDebitId());
            List<Entry> changes = CombinedDebit.separate(bank, items);
            if (changes.isEmpty()) {
                respond(callback, "合并扣款已变化，请重新查看");
                return;
            }
            respond(callback, save(changes) ? "已分开，银行扣款单独计入支出" : "暂时无法保存");
        });
    }

    private boolean canResolve(Entry pending, Entry original) {
        return !outdated(pending) && !outdated(original);
    }

    /**
     * 只合并在预览中勾选的组，使用同一笔事务保存凭证和防重码。
     */
    void confirmPairs(Map<Entry, Entry> selected, Consumer<String> callback) {
        Map<Entry, Entry> confirmed = new LinkedHashMap<>(selected);
        worker.execute(() -> {
            if (!ready()) {
                respond(callback, "账本暂不可用");
                return;
            }
            List<Entry> changes = book.confirmPairs(confirmed);
            if (changes.isEmpty()) {
                respond(callback, "账目已更新，请重新核对");
                return;
            }
            String result = "已合并 " + confirmed.size() + " 组，收支金额不变";
            respond(callback, save(changes) ? result : "未能保存，请重试");
        });
    }

    /**
     * 仅保存这次核对需要的两份原始快照。账本再有变动时撤销即过期。
     */
    static final class Decision {
        /**
         * 核对前已入账的记录。
         */
        final Entry original;

        /**
         * 等待用户判断的提醒。
         */
        final Entry pending;

        /**
         * 合并结果或单独确认的第二笔。
         */
        final Entry posted;

        /**
         * 核对完成时的账本版本，仅在写入线程比较。
         */
        private final long version;

        private Decision(Entry original, Entry pending, Entry posted, long version) {
            this.original = original;
            this.pending = pending;
            this.posted = posted;
            this.version = version;
        }

        boolean merged() {
            return original.getId().equals(posted.getId());
        }
    }

    /**
     * 重用批量核对的唯一性校验，两种选择都必须基于用户看到的那一对。
     */
    void decide(Entry pending, Entry original, boolean merge, Consumer<Decision> done, Consumer<String> failed) {
        worker.execute(() -> {
            if (!ready() || !canResolve(pending, original)) {
                respond(failed, "账目已更新，请重新核对");
                return;
            }
            List<Entry> changes = book.confirmPairs(Collections.singletonMap(pending, original));
            if (changes.isEmpty()) {
                respond(failed, "候选已变化，请重新核对");
                return;
            }
            if (!merge) {
                Entry separate = pending.copy();
                separate.setReview("");
                separate.setRelated("");
                separate.setEdited(true);
                changes = Collections.singletonList(separate);
            }
            if (!save(changes)) {
                respond(failed, "未能保存，请重试");
                return;
            }
            Decision result = new Decision(original, pending, changes.get(0), revision);
            main.post(() -> done.accept(result));
        });
    }

    /**
     * 一次性恢复两条记录及原来的防重码，不能覆盖核对后发生的编辑或新入账。
     */
    void undoDecision(Decision result, Runnable done, Consumer<String> failed) {
        worker.execute(() -> {
            boolean valid = ready() && revision == result.version;
            if (!valid || outdated(result.posted)) {
                respond(failed, "账本已有新变化，无法撤销这次核对");
                return;
            }
            List<Entry> restore = new ArrayList<>();
            restore.add(result.original);
            restore.add(result.pending);
            if (!save(restore)) {
                respond(failed, "撤销未能保存，请重试");
                return;
            }
            main.post(done);
        });
    }

    void resolve(Entry pending, Entry original, Consumer<String> callback) {
        worker.execute(() -> {
            if (!ready() || !canResolve(pending, original)) {
                respond(callback, "账目已更新，请重新打开");
                return;
            }
            if (!pending.getDebitId().isEmpty()) {
                respond(callback, "请先在账目详情中分开银行扣款");
                return;
            }
            List<Entry> actions = new ArrayList<>();
            if (original != null) {
                Entry combined = Book.merge(original, pending);
                combined.setReview("");
                combined.setEdited(true);
                actions.add(combined);
            }
            actions.add(Book.removed(pending, original != null));
            if (!save(actions)) {
                respond(callback, "账本写入失败");
                return;
            }
            respond(callback, original == null ? "记录已移除" : "已合并为一笔");
        });
    }

    /**
     * 写入已确认的静态快照，与收款通知所在的账本工作线程分离。
     */
    void export(Uri uri, AnalysisExport export, Consumer<String> callback) {
        Thread writer = new Thread(() -> {
            try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) {
                    respond(callback, "无法打开所选文件，请尝试手机本地目录");
                    return;
                }
                export.write(output);
            } catch (IOException | JSONException | RuntimeException failure) {
                respond(callback, "导出未完成，请勿使用残留文件，检查空间后重试");
                return;
            }
            respond(callback, "已保存 " + export.size() + " 笔，分享前请检查明文内容");
        }, "jingzhang-export");
        writer.start();
    }

    /**
     * 月份、账目版本和撤销状态在同一工作线程读取，预览时不改账。
     */
    void previewCleanup(YearMonth month, Consumer<CleanupPlan> success, Consumer<String> fail) {
        worker.execute(() -> {
            if (!ready()) {
                respond(fail, "账本暂不可用");
                return;
            }
            YearMonth previous = undo.isEmpty() ? null
                : YearMonth.from(Ui.local(undo.values().iterator().next().getTime()));
            CleanupPlan plan = new CleanupPlan(book, month, revision, previous);
            main.post(() -> success.accept(plan));
        });
    }

    void applyCleanup(CleanupPlan plan, List<CleanupPlan.Group> groups, Consumer<String> callback) {
        List<CleanupPlan.Group> selected = new ArrayList<>(groups);
        worker.execute(() -> {
            if (!ready() || plan.version != revision) {
                respond(callback, "账本已变化，请重新预览");
                return;
            }
            List<Entry> changes = plan.changes(book, selected);
            if (changes.isEmpty()) {
                respond(callback, "未找到可整理的记录");
                return;
            }
            Map<String, Entry> original = new LinkedHashMap<>();
            for (Entry change : changes) {
                original.put(change.getId(), book.get(change.getId()));
            }
            boolean ok = save(changes, null, original);
            respond(callback, ok ? "已整理 " + selected.size() + " 组，可在整理本月中撤销" : "未能保存，本次未整理");
        });
    }

    void undoCleanup(CleanupPlan plan, Consumer<String> callback) {
        worker.execute(() -> {
            boolean current = ready() && plan.version == revision;
            if (!current || undo.isEmpty()) {
                respond(callback, "账本已变化，请重新预览");
                return;
            }
            boolean ok = save(undo.values(), null, Collections.emptyMap());
            respond(callback, ok ? "已还原上次整理前的记录" : "未能撤销，账本未变动");
        });
    }

    void preview(Uri uri, Consumer<Plan> success, Consumer<String> fail) {
        worker.execute(() -> {
            if (!ready()) {
                respond(fail, "账本暂不可用");
                return;
            }
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) {
                    respond(fail, "无法读取所选文件");
                    return;
                }
                BillFile.Result parsed = BillFile.read(stream);
                Plan result = new Plan(parsed, book.fork(), revision);
                main.post(() -> success.accept(result));
            } catch (BillFile.InvalidFile invalid) {
                respond(fail, invalid.getMessage());
            } catch (IOException | RuntimeException invalid) {
                respond(fail, "文件无法解析。请选择已解压的微信或支付宝个人对账文件。");
            }
        });
    }

    void accept(Plan plan, Consumer<String> callback) {
        worker.execute(() -> {
            if (!ready() || plan.version != revision) {
                respond(callback, "账本刚刚有变化，请重新选择账单核对");
                return;
            }
            boolean ok = save(plan.changed.values());
            long updated = plan.changed.values().stream().filter(row -> !row.getIgnored()).count();
            respond(callback, ok ? "对账完成，已更新 " + updated + " 笔" : "写入失败，未导入");
        });
    }

    private void respond(Consumer<String> callback, String result) {
        main.post(() -> callback.accept(result));
    }

    private boolean save(Collection<Entry> changes) {
        return save(changes, null);
    }

    /**
     * 统一提交账本和可选的规则变更，再发布界面快照。
     */
    private boolean save(Collection<Entry> changes, CategoryRules next) {
        boolean invalidate = CleanupPlan.touches(undo.keySet(), changes);
        return save(changes, next, invalidate ? Collections.emptyMap() : null);
    }

    private boolean save(Collection<Entry> changes, CategoryRules next, Map<String, Entry> restore) {
        if (!ready()) {
            return false;
        }
        List<Entry> added = new ArrayList<>();
        try {
            vault.save(changes, next, restore);
            if (restore != null) {
                undo = restore;
            }
            if (next != null) {
                book.setRules(next);
                rules = next;
            }
            for (Entry row : changes) {
                if (ReviewAlerts.newReview(book.get(row.getId()), row)) {
                    added.add(row);
                }
                book.put(row);
            }
            revision++;
            snapshot = book.visible();
        } catch (GeneralSecurityException | JSONException | RuntimeException unavailable) {
            error = true;
            return false;
        } finally {
            refresh();
        }
        alerts.committed(snapshot, added);
        if (options.categoryAlerts()) {
            categoryAlerts.refresh();
        }
        return true;
    }

    static final class Plan {
        private final Map<String, Entry> changed = new LinkedHashMap<>();
        private final long version;
        /**
         * 来源平台和解析结果独立展示，预览不包含原文件正文。
         */
        private final String source;
        /**
         * 文件中不满足导入条件的行。
         */
        private final int skipped;
        /**
         * 新增并计入收支的记录。
         */
        private int inserted;
        /**
         * 需要用户核对的记录。
         */
        private int review;
        /**
         * 可以补充已有账目的凭证。
         */
        private int matched;
        /**
         * 已经存在且无需更新的记录。
         */
        private int unchanged;

        private Plan(BillFile.Result result, Book view, long version) {
            this.version = version;
            source = result.name();
            skipped = result.skipped();
            for (Entry incoming : result.entries()) {
                Entry record = view.reconcile(incoming);
                if (record == null) {
                    unchanged++;
                } else {
                    if (view.get(record.getId()) != null) {
                        matched++;
                    } else if (record.pending()) {
                        review++;
                    } else {
                        inserted++;
                    }
                    for (Entry change : view.changes(record)) {
                        view.put(change);
                        changed.put(change.getId(), change);
                    }
                }
            }
        }

        boolean empty() {
            return changed.isEmpty();
        }

        String source() {
            return source;
        }

        int skipped() {
            return skipped;
        }

        int inserted() {
            return inserted;
        }

        int matched() {
            return matched;
        }

        int review() {
            return review;
        }

        int unchanged() {
            return unchanged;
        }
    }
}

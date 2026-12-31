package cn.jingzhang.local;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 用本机手选记录填补具体商户的空分类。推断结果不作为样本，改错或删除后立即移出索引。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class CategoryHistory {
    private static final int MIN_DAYS = 3;
    private static final long HISTORY_MS = 180L * 86_400_000;

    /**
     * 仅在账本工作线程维护。商户名称、分类和账户均不写入新的存储位置。
     */
    private final Map<String, List<Entry>> selected = new HashMap<>();

    /**
     * 随账本替换条目，排除未核对、投资、退款、组合支付和聚合平台。
     */
    void replace(Entry before, Entry after) {
        String old = sample(before);
        if (!old.isEmpty()) {
            List<Entry> rows = selected.get(old);
            rows.remove(before);
            if (rows.isEmpty()) {
                selected.remove(old);
            }
        }
        String key = sample(after);
        if (!key.isEmpty()) {
            selected.computeIfAbsent(key, unused -> new ArrayList<>()).add(after);
        }
    }

    private static String sample(Entry row) {
        if (row == null || !row.posted()) {
            return "";
        }
        if (row.getKind() != Entry.Kind.EXPENSE || row.getFunding() != null) {
            return "";
        }
        return PurchaseDetails.USER.equals(row.details().basis()) ? shop(row) : "";
    }

    private static String shop(Entry row) {
        String key = Categories.learningKey(row.getMerchant());
        return key.equals(Categories.learningKey(row.getPlatform())) ? "" : key;
    }

    /**
     * 只填补缺项。商户相同但手选分类不一致时，即便某项占多数也不代选。
     */
    String suggest(Entry row, CategoryRules rules) {
        if (!rules.learning() || !Book.canFillCategory(row)) {
            return "";
        }
        if (PurchaseDetails.USER.equals(row.details().merchantSource())) {
            return "";
        }
        String key = shop(row);
        if (key.isEmpty() || rules.merchants().keySet().stream().anyMatch(k -> key.equals(Categories.learningKey(k)))) {
            return "";
        }
        Set<LocalDate> days = new HashSet<>();
        String path = "";
        for (Entry prior : selected.getOrDefault(key, Collections.emptyList())) {
            if (Math.abs(prior.getTime() - row.getTime()) > HISTORY_MS) {
                continue;
            }
            String category = Categories.path(prior);
            if (!path.isEmpty() && !category.equals(path)) {
                return "";
            }
            days.add(Ui.local(prior.getTime()).toLocalDate());
            path = category;
        }
        if (days.size() < MIN_DAYS || excluded(path)) {
            return "";
        }
        return rules.exists(path) ? path : "";
    }

    private static boolean excluded(String category) {
        return Facts.OTHER.equals(category) || Facts.GIFT.equals(category);
    }

    /**
     * 通知只用个人习惯排列候选项。相同金额、时段和卡片都不能直接决定用途。
     */
    static List<String> choices(Entry row, List<Entry> ledger, CategoryRules rules) {
        List<String> paths = rules.choices("");
        if (!rules.learning()) {
            return paths;
        }
        Map<String, Integer> scores = new HashMap<>();
        String merchant = shop(row);
        for (Entry prior : ledger) {
            long age = row.getTime() - prior.getTime();
            if (age <= 0 || age > HISTORY_MS) {
                continue;
            }
            if (prior.getKind() != Entry.Kind.EXPENSE || !prior.posted()) {
                continue;
            }
            String basis = prior.details().basis();
            if (!PurchaseDetails.USER.equals(basis) && !PurchaseDetails.RULE.equals(basis)) {
                continue;
            }
            if (excluded(prior.getCategory())) {
                continue;
            }
            int score = relevance(row, prior, merchant);
            scores.merge(prior.getCategory(), score, Integer::sum);
        }
        paths.sort((a, b) -> Integer.compare(scores.getOrDefault(b, 0), scores.getOrDefault(a, 0)));
        return paths;
    }

    private static int relevance(Entry row, Entry prior, String merchant) {
        int weight = 1;
        if (!merchant.isEmpty() && merchant.equals(shop(prior))) {
            weight += 12;
        }
        if (row.getCents().equals(prior.getCents())) {
            weight += 3;
        }
        if (!row.getAccount().isEmpty() && row.getAccount().equals(prior.getAccount())) {
            weight += 2;
        }
        if (!row.getChannel().isEmpty() && row.getChannel().equals(prior.getChannel())) {
            weight++;
        }
        if (Ui.local(row.getTime()).getDayOfWeek() == Ui.local(prior.getTime()).getDayOfWeek()) {
            weight++;
        }
        if (Ui.local(row.getTime()).getHour() == Ui.local(prior.getTime()).getHour()) {
            weight += 2;
        }
        return weight;
    }
}

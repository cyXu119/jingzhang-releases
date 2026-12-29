package cn.jingzhang.local;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 欧洲央行同日的欧元基准报价。换算时用人民币报价除以原币报价。
 */
final class RateTable {
    private static final String BASE = "EUR";
    private static final String YUAN = "CNY";
    private static final String DOLLAR = "USD";
    private static final int GRACE_DAYS = 7;
    private static final int MAX_ROWS = 100;
    private static final int SCALE = 10;
    private static final Pattern ISO = Pattern.compile("[A-Z]{3}");
    private static final Pattern PRICE = Pattern.compile("[0-9]{1,7}(?:\\.[0-9]{1,10})?");
    private final LocalDate day;
    private final Map<String, BigDecimal> quotes = new HashMap<>();

    private RateTable(LocalDate day) {
        this.day = day;
    }

    static RateTable read(String json, LocalDate today) throws JSONException {
        JSONArray entries = new JSONArray(json);
        if (entries.length() == 0 || entries.length() > MAX_ROWS) {
            throw new JSONException("汇率表不完整");
        }
        String date = entries.getJSONObject(0).getString("date");
        RateTable table = new RateTable(LocalDate.parse(date));
        if (!table.usable(today)) {
            throw new JSONException("汇率日期异常");
        }
        for (int i = 0; i < entries.length(); i++) {
            JSONObject quote = entries.getJSONObject(i);
            if (!BASE.equals(quote.getString("base")) || !date.equals(quote.getString("date"))) {
                throw new JSONException("汇率基准不一致");
            }
            String currency = quote.getString("quote");
            String value = quote.get("rate").toString();
            if (!ISO.matcher(currency).matches() || !PRICE.matcher(value).matches()) {
                throw new JSONException("汇率格式异常");
            }
            BigDecimal price = new BigDecimal(value);
            if (price.signum() <= 0 || table.quotes.put(currency, price) != null) {
                throw new JSONException("汇率重复或非正数");
            }
        }
        if (!table.quotes.containsKey(YUAN) || !table.quotes.containsKey(DOLLAR)) {
            throw new JSONException("缺少基础报价");
        }
        // 有些汇率表包含 EUR/EUR = 1。先验证返回数据的唯一性，再补上可省略的基准币。
        BigDecimal identity = table.quotes.putIfAbsent(BASE, BigDecimal.ONE);
        if (identity != null && identity.compareTo(BigDecimal.ONE) != 0) {
            throw new JSONException("基准币报价异常");
        }
        return table;
    }

    boolean usable(LocalDate today) {
        return !day.isAfter(today) && !day.isBefore(today.minusDays(GRACE_DAYS));
    }

    String date() {
        return day.toString();
    }

    BigDecimal yuanPer(String code) {
        BigDecimal original = quotes.get(code);
        if (original == null) {
            return null;
        }
        return quotes.get(YUAN).divide(original, SCALE, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    boolean apply(Entry row) {
        if (!row.awaitingRate()) {
            return false;
        }
        BigDecimal rate = yuanPer(row.getForeign().code());
        if (rate == null) {
            row.setReview("参考汇率缺少该币种，请核对");
            return true;
        }
        ForeignAmount.convert(row, rate, date());
        return true;
    }
}

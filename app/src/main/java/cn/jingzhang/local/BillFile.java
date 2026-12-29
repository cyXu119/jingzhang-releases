package cn.jingzhang.local;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 个人对账文件导入。按表头而非固定行号定位，解析成功后仍需用户确认。
 */
final class BillFile {
    static final int MAX_ROWS = 16_000;
    static final int MAX_COLUMNS = 42;
    static final int MAX_FIELD = 2048;
    private static final int MAX_BYTES = 12 * 1024 * 1024;
    private static final int HEADER_LIMIT = 80;
    private static final int MIN_FILE_LENGTH = 4;
    private static final int MIN_COLUMNS = 2;
    private static final byte OLE_MARKER = (byte) 0xd0;
    private static final byte UTF16_LOW = (byte) 0xff;
    private static final byte UTF16_HIGH = (byte) 0xfe;
    private static final String TIME = "交易时间";
    private static final String SIDE = "收/支";
    private static final String PARTY = "交易对方";
    private static final String YUAN = "金额(元)";
    private static final String PRICE = "金额";
    private static final String EXPENSE = "支出";
    private static final String INCOME = "收入";
    private static final BigDecimal SECONDS_PER_DAY = BigDecimal.valueOf(86_400);
    private static final Pattern NUMBER_DATE = Pattern.compile("\\d{5}(?:\\.\\d{1,12})?");
    private static final DateTimeFormatter CLOCK = new DateTimeFormatterBuilder()
        .appendPattern("uuuu-M-d H:mm[:ss][.SSS]").toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");

    private BillFile() {}

    static final class InvalidFile extends IOException {
        private static final long serialVersionUID = 1L;

        InvalidFile(String message) {
            super(message);
        }
    }

    static final class Result {
        private final String name;
        private final List<Entry> entries = new ArrayList<>();
        private int skipped;

        Result(String name) {
            this.name = name;
        }

        String name() {
            return name;
        }

        List<Entry> entries() {
            return entries;
        }

        int skipped() {
            return skipped;
        }
    }

    static Result read(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int size;
        while ((size = stream.read(buffer)) >= 0) {
            if (bytes.size() + size > MAX_BYTES) {
                throw new InvalidFile("文件超过 12 MB，请按更短的日期范围导出");
            }
            bytes.write(buffer, 0, size);
        }
        byte[] data = bytes.toByteArray();
        if (data.length < MIN_FILE_LENGTH) {
            throw new InvalidFile("文件中没有账单");
        }
        if (data[0] == 'P' && data[1] == 'K') {
            return convert(XlsxTable.read(data));
        }
        if (data[0] == OLE_MARKER || data[0] == '%') {
            throw new InvalidFile("请选择用于个人对账的 CSV 或 XLSX，不支持 PDF 和 XLS");
        }
        return convert(csv(decode(data)));
    }

    private static String decode(byte[] data) throws InvalidFile {
        if (data[0] == UTF16_LOW && data[1] == UTF16_HIGH) {
            return new String(data, StandardCharsets.UTF_16LE);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException notUtf8) {
            try {
                return Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(data)).toString();
            } catch (CharacterCodingException unreadable) {
                throw new InvalidFile("文件编码无法识别，请使用原始个人对账文件");
            }
        }
    }

    private static List<List<String>> csv(String text) throws InvalidFile {
        List<List<String>> result = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int start = text.charAt(0) == '\ufeff' ? 1 : 0;
        for (int i = start; i <= text.length(); i++) {
            char c = i == text.length() ? '\n' : text.charAt(i);
            boolean quoteAllowed = cell.length() == 0 || quoted;
            if (c == '"' && quoteAllowed) {
                boolean escaped = i + 1 < text.length() && text.charAt(i + 1) == '"';
                if (quoted && escaped) {
                    cell.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && delimiter(c)) {
                row.add(cell.toString());
                cell.setLength(0);
                if (c != ',') {
                    if (row.size() > 1 || !row.get(0).isEmpty()) {
                        result.add(row);
                    }
                    row = new ArrayList<>();
                }
            } else {
                cell.append(c);
            }
            boolean tableFull = result.size() > MAX_ROWS || row.size() > MAX_COLUMNS;
            if (tableFull || cell.length() > MAX_FIELD) {
                throw new InvalidFile("表格过大或格式异常，请按月导出原始账单");
            }
        }
        if (quoted) {
            throw new InvalidFile("CSV 引号不完整，请重新导出");
        }
        return result;
    }

    private static boolean delimiter(char value) {
        return value == ',' || value == '\r' || value == '\n';
    }

    private static boolean hasHeader(Map<String, Integer> header) {
        boolean identity = header.containsKey(TIME) && header.containsKey(PARTY);
        boolean amount = header.containsKey(YUAN) || header.containsKey(PRICE);
        return identity && amount && header.containsKey(SIDE);
    }

    private static Result convert(List<List<String>> rows) throws InvalidFile {
        Map<String, Integer> header = new HashMap<>();
        int start = 0;
        for (List<String> row : rows) {
            start++;
            header.clear();
            for (int i = 0; i < row.size(); i++) {
                String key = Facts.tidy(row.get(i)).replace(" ", "");
                header.put(key, i);
            }
            if (hasHeader(header)) {
                break;
            }
            if (start >= HEADER_LIMIT) {
                throw new InvalidFile("找不到个人账单表头，请使用微信或支付宝的原始账单");
            }
        }
        if (!hasHeader(header)) {
            throw new InvalidFile("未识别到交易明细，请使用微信或支付宝的个人对账文件");
        }
        boolean wechat = header.containsKey("当前状态") || header.containsKey("商户单号");
        boolean alipay = header.containsKey("收/付款方式") || header.containsKey("交易订单号");
        if (wechat == alipay) {
            throw new InvalidFile("无法确定账单来源，请保留原始表头");
        }
        Result result = new Result(wechat ? "微信账单" : "支付宝账单");
        Map<String, Integer> occurrences = new HashMap<>();
        for (int i = start; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.size() < MIN_COLUMNS) {
                continue;
            }
            Entry entry = transaction(header, row, wechat, occurrences);
            if (entry == null) {
                result.skipped++;
            } else {
                result.entries.add(entry);
            }
        }
        result.entries.sort(Comparator.comparing(Entry::getTime));
        return result;
    }

    private static Entry transaction(Map<String, Integer> columns, List<String> row, boolean wechat,
        Map<String, Integer> occurrences) {
        Long time = timestamp(field(columns, row, TIME));
        String price = field(columns, row, YUAN, PRICE);
        Long cents = Money.parse(price);
        String status = field(columns, row, "当前状态", "交易状态");
        if (time == null || cents == null) {
            return null;
        }
        boolean unsuccessful = Facts.any(status, "失败", "关闭", "取消", "待支付", "未支付", "待付款", "未付款",
            "处理中", "已过期", "等待确认", "未成功", "待收款", "退款中", "交易中", "待入账");
        if (unsuccessful || Money.foreign(price)) {
            return null;
        }
        String side = field(columns, row, SIDE);
        String type = field(columns, row, "交易类型", "交易分类");
        String product = field(columns, row, "商品", "商品说明", "商品名称");
        String counterparty = field(columns, row, PARTY);
        String method = field(columns, row, "支付方式", "收/付款方式", "付款方式");
        String reference = field(columns, row, "交易单号", "交易订单号");
        String details = type + " " + product + " " + counterparty;
        boolean packet = wechat && WechatGift.isBill(type, product);
        boolean repayment = Facts.any(details, "信用卡还款", "还信用卡", "花呗还款", "白条还款", "月付还款", "信用借还");
        boolean service = EXPENSE.equals(side) && Facts.any(details, "话费充值", "手机充值", "流量充值", "宽带缴费",
            "电费充值", "水费充值", "燃气充值");
        boolean recharge = type.contains("充值") && !service;
        boolean transfer = recharge || Facts.any(type, "转账", "提现", "理财", "转入", "转出", "偿还");
        boolean wechatTransfer = wechat && type.contains("转账");
        boolean confirmed = wechatTransfer && WechatReceipt.transferNotice(type + status);
        Entry entry = new Entry();
        boolean refundStatus = !EXPENSE.equals(side) && Facts.any(status, "退款成功", "已退款");
        boolean refundType = type.contains("退款") || product.startsWith("退款-");
        boolean giftReturn = packet && !EXPENSE.equals(side);
        if (giftReturn && Facts.any(status, "已退还", "已退回", "已退款")) {
            refundStatus = true;
        }
        if (refundStatus || refundType) {
            entry.setKind(Entry.Kind.REFUND);
        } else if (repayment || transfer) {
            entry.setKind(Entry.Kind.TRANSFER);
            if (repayment) {
                entry.details().repayment();
            }
            boolean personal = !repayment && type.contains("转账");
            if (personal && !confirmed) {
                entry.setReview("请确认转账用途");
            }
        } else if (INCOME.equals(side)) {
            entry.setKind(Entry.Kind.INCOME);
        } else if (EXPENSE.equals(side)) {
            entry.setKind(Entry.Kind.EXPENSE);
        } else {
            return null;
        }
        entry.setTime(time);
        entry.setCents(cents);
        entry.setMerchant(wechatTransfer ? "微信转账" : Facts.shop(counterparty));
        entry.setAccount(Facts.account(method, ""));
        entry.setPlatform(Facts.platform(details));
        entry.setChannel(wechat ? "微信支付" : "支付宝");
        Source source = wechat ? Source.WECHAT_BILL : Source.ALIPAY_BILL;
        if (!entry.getMerchant().isEmpty()) {
            entry.details().setMerchantSource(source.label());
        }
        boolean purchase = entry.getKind() == Entry.Kind.EXPENSE || entry.getKind() == Entry.Kind.REFUND;
        if (purchase && !packet) {
            entry.details().setProduct(product, source.label());
            entry.details().readScene(type + " " + entry.details().product());
            Categories.infer(entry, type, PurchaseDetails.BILL);
        }
        if (packet) {
            WechatGift.label(entry);
        } else if (!wechat) {
            Funding.read(entry, method, true);
        }
        entry.sources().add(source);
        boolean placeholder = reference.equals("/") || reference.equals("-");
        if (!reference.isEmpty() && !placeholder) {
            entry.signatures().add(PaymentParser.referenceKey(entry, reference));
        } else {
            String text = entry.getChannel() + "|" + time + "|" + cents + "|" + side + "|" + details + "|" + method;
            String key = Facts.stamp(text);
            int occurrence = occurrences.merge(key, 1, Integer::sum);
            entry.signatures().add("file:" + key + ":" + occurrence);
        }
        return entry;
    }

    private static String field(Map<String, Integer> columns, List<String> row, String... names) {
        for (String name : names) {
            Integer index = columns.get(name);
            if (index != null && index < row.size()) {
                return Facts.tidy(row.get(index));
            }
        }
        return "";
    }

    private static Long timestamp(String input) {
        try {
            LocalDateTime local;
            if (NUMBER_DATE.matcher(input).matches()) {
                long seconds = new BigDecimal(input).multiply(SECONDS_PER_DAY)
                    .setScale(0, RoundingMode.HALF_UP).longValueExact();
                local = LocalDateTime.of(1899, 12, 30, 0, 0).plusSeconds(seconds);
            } else {
                local = LocalDateTime.parse(input.replace('/', '-'), CLOCK);
            }
            if (!Facts.validYear(local.getYear())) {
                return null;
            }
            return local.atZone(CHINA).toInstant().toEpochMilli();
        } catch (DateTimeException invalid) {
            return null;
        }
    }
}

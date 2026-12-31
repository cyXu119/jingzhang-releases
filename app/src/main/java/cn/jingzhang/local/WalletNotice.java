package cn.jingzhang.local;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从可信支付通知中分清本次结果、下次预告和营销文案，再交给金额及用途识别。
 *
 * @author Codex
 * @date 2026/12/31
 */
final class WalletNotice {
    private static final String CASH = yuan(Money.NUMBER);
    private static final String ACTION = "(?:扣款|扣费|消费|付款|支付|代扣|收款|续费|还款)";
    private static final Pattern SENSITIVE = Pattern.compile("验证码|动态口令|动态码|安全码|校验码|密码|授权码|交易验证|登录");
    private static final Pattern SUMMARY = Pattern.compile("交易汇总|消费汇总|收支汇总|消费小计|收款汇总|"
        + "(?:支付|付款|扣款|收款|支出|消费|合计|共|累计)\\s*(?:共)?\\s*[0-9一二两三四五六七八九十]+\\s*笔"
        + "(?!.{0,4}(?:成功|到账))");
    private static final Pattern FAILED = Pattern.compile("失败|未成功|未完成|不成功|未扣款|未扣费|被拒|"
        + "交易已关闭|(?:交易|支付|付款|扣款|收款|订单)(?:正在)?处理中|尚未到账|未到账|暂未支付|未实际扣款|"
        + "不会(?:再)?扣款|交易存在风险|请确认是否为本人");
    private static final Pattern PAYEE = Pattern.compile("(?:对方|收款方|商家|商户)(?:已(?:确认)?|确认)收款");
    private static final Pattern RECEIPT = Pattern.compile("(?:商家|商户|对方)已收到[你您]支付的\\s*(" + CASH + ")");
    private static final Pattern DEDUCTION = Pattern.compile("已为[你您]扣除(会员费|话费|电费|水费|燃气费)\\s*(" + CASH + ")");
    private static final Pattern FREE = Pattern.compile("(?:付款|支付|支出|扣款|实付|实扣)(?:成功|金额)?"
        + "[为: ]*" + yuan("0(?:\\.0{1,2})?"));
    private static final Pattern OFFER = Pattern.compile("(?:支付|付款|扣款|消费)\\s*" + CASH + "(?:即可|可)?享");
    private static final Pattern CONDITION = Pattern.compile(ACTION + "(?:成功|完成)?后(?:可|将|即|有|享|领|得|赠|送)"
        + "|(?:即可|可享|有机会|可得|才可|可参与)|若(?:您|你)?(?:已)?" + ACTION);
    private static final Pattern FUTURE = Pattern.compile("(?:明天|明日|下期|下次|下月|预计|预估|将要|即将|将自动|"
        + "计划|尚需|需支付|应支付|需要支付|需付款|请尽快|请在|请于|拟于|预约|待支付|将于|将在|预告|提醒您尽快)"
        + ".{0,22}" + ACTION + "|(?:将|请|需|待|应)(?:自动)?" + ACTION
        + "|将(?:在|于).{1,20}(?:执行|生效)|扣款预告|扣费预告|待续费");
    private static final Pattern RETRY = Pattern.compile("(?:首次|第一次)?" + ACTION + "(?:\\s*" + CASH + ")?"
        + "(?:失败|未成功)[,。; 后]*(?:重试|重新支付|重新付款|重新扣款|再次付款|再次支付)(?:后)?"
        + "(?:付款|支付|扣款)?(?:已)?成功(?=\\s*[, :]*" + CASH + ")");
    private static final Pattern PAID = Pattern.compile("已(?:成功)?(?:支付|付款|扣费|扣款|收款|支出)|"
        + "(?:付款|支付|扣款|收款|充值|缴费|缴纳|续费|消费|交易)成功|成功(?:支付|付款|收款)|"
        + "[你您]有一笔.{0,22}支出|收款到账|付款完成|收到付款|已原路退回|退款到账|退款成功");
    private static final Pattern PERIOD_TOTAL = Pattern.compile("(?:本月|本周|今日|今天|当天|当日|上月|昨日|本年)"
        + "(?:累计|合计|共计|共)(?:已)?(?:支付|支出|消费|收款|收入|付款|扣款)");
    private static final Pattern TAIL = Pattern.compile("[,。;! ]+((?:下次|下月|下期|预计下|预计于下|预计将于下)"
        + "|" + PERIOD_TOTAL.pattern()
        + "|(?:支付|付款|完成|交易|收款)(?:成功)?后(?:可|即|领)|完成(?:支付|付款)可领|(?:可|点击|点此|立即|去|快来)领"
        + "|领取\\d|恭喜[你您]获得|参与抽奖|点击抽奖|支付有礼|赠送\\d)[^,。;!]*");
    private static final Pattern RETAIN = Pattern.compile("退款|退回|冲正|撤销|未扣|失败|已收款|已到账|交易单号|"
        + "实付金额|实际支付|已付款|已支付|已扣款|商户:|订单号|付款方式");
    private static final Pattern DISCOUNT = Pattern.compile("满\\d+(?:\\.\\d+)?元?减\\d+(?:\\.\\d+)?元?"
        + "(?=\\s*[, ]*(?:本次|本单|本笔|订单)实付\\s*[: ]*" + CASH + ")");
    private static final Pattern SUCCESSFUL_DEBIT = Pattern.compile("已扣\\s*(" + CASH + ")\\s*成功");
    private static final Pattern INCOME = Pattern.compile("(?:已成功收款|成功收款|支付宝到账|收款成功|收款到账|已收钱)"
        + "[ ,:]*(?:已(?:存入|转入)(?:余额|零钱)\\s*)?(" + CASH + ")|收款\\s*(" + CASH + ")\\s*已到账");
    private static final Pattern CONFIRMED_AMOUNT = Pattern.compile("(?:已付款|已支付|已扣款|实付|实扣|实际支付|实际扣款|实际付款)"
        + "[金额为共计: ]*(" + CASH + ")");
    private static final Pattern CASHBACK = Pattern.compile("^(?:红包到账|支付宝|交易提醒)\\s*"
        + "支付宝发红包[你您]赚现金奖励[, ]+(?:已)?到账\\s*(" + CASH + ")[。! ]*$");

    private static final Pattern COLLECTED = Pattern.compile("^(?:支付宝|交易提醒|收钱到账|收款提醒)\\s+"
        + "(?:支付宝)?收钱到账[: ]*(" + CASH + ")[。! ]*$");

    private WalletNotice() {}

    /**
     * 金额需带币种前缀或元后缀。防止把 ¥0.01 的开头或千位分隔符前的数字当成完整金额。
     */
    private static String yuan(String digits) {
        return "(?:(?:人民币|¥|RMB|CNY)\\s*" + digits + "(?![\\d.]|,\\d)(?:\\s*元)?|" + digits + "\\s*元)";
    }

    /**
     * 负面状态和敏感内容先于金额判断。只接受同句中写明重试成功且带金额的结果。
     */
    static String current(String text, Source source) {
        if (SENSITIVE.matcher(text).find() || SUMMARY.matcher(text).find()) {
            return "";
        }
        String result = RETRY.matcher(text).replaceFirst("支付成功");
        if (FAILED.matcher(result).find()) {
            return "";
        }
        if (OFFER.matcher(result).find() && !PAID.matcher(result).find()) {
            return "";
        }
        result = RECEIPT.matcher(result).replaceFirst("已支付$1");
        result = DEDUCTION.matcher(result).replaceFirst("$1 已扣款$2");
        Matcher payee = PAYEE.matcher(result);
        if (payee.find()) {
            String prefix = result.substring(0, payee.start());
            if (!PAID.matcher(prefix).find() || Money.extract(prefix) == null) {
                return "";
            }
            result = payee.replaceAll(" ");
        }
        result = withoutOffers(result);
        boolean hypothetical = CONDITION.matcher(result).find() || FUTURE.matcher(result).find();
        if (hypothetical || PERIOD_TOTAL.matcher(result).find()) {
            return "";
        }
        if (source == Source.ALIPAY) {
            result = CASHBACK.matcher(result).replaceFirst("收款到账$1");
            result = COLLECTED.matcher(result).replaceFirst("收款到账$1");
        }
        result = DISCOUNT.matcher(result).replaceFirst("");
        result = SUCCESSFUL_DEBIT.matcher(result).replaceFirst("已扣款$1");
        return received(result);
    }

    private static String withoutOffers(String text) {
        Matcher tail = TAIL.matcher(text);
        if (!tail.find()) {
            return text;
        }
        String prefix = text.substring(0, tail.start());
        if (!PAID.matcher(prefix).find() || Money.extract(prefix) == null) {
            return text;
        }
        StringBuffer result = new StringBuffer();
        do {
            if (!RETAIN.matcher(tail.group()).find()) {
                tail.appendReplacement(result, " ");
            }
        } while (tail.find());
        return tail.appendTail(result).toString().trim();
    }

    static boolean zeroPayment(String text) {
        return FREE.matcher(text).find();
    }

    static boolean conflictingAmounts(String text, long amount) {
        Matcher prices = CONFIRMED_AMOUNT.matcher(text);
        while (prices.find()) {
            Long paid = Money.parse(prices.group(1).replace(" ", ""));
            if (paid != null && paid != amount) {
                return true;
            }
        }
        return false;
    }

    private static String received(String text) {
        if (Facts.any(text, "退款", "退回", "转账", "返现", "红包", "奖励")) {
            return text;
        }
        Matcher income = INCOME.matcher(text);
        if (!income.find()) {
            return text;
        }
        String amount = income.group(1) == null ? income.group(2) : income.group(1);
        return income.replaceFirst(Matcher.quoteReplacement("收款成功 收款金额" + amount));
    }
}

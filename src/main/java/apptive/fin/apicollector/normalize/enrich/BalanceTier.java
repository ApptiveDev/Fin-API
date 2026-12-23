package apptive.fin.apicollector.normalize.enrich;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 공시에 "1천만원 이하 : 2.35%"처럼 적힌 잔액 구간 하나. min은 초과(없으면 0), max는 이하(끝이 없으면 null)로 본다.
 */
record BalanceTier(long min, Long max, BigDecimal rate) {

    private static final String AMOUNT = "(\\d[\\d,]*)\\s*(억|천만|백만|십만|만|천)?\\s*원";
    // [하한 ~] 금액 이하|미만|초과|이상 : 금리. "%p"는 구간 금리가 아니라 가산금리라 제외한다.
    private static final Pattern TIER_PATTERN = Pattern.compile(
            "(?:" + AMOUNT + "\\s*(?:초과|이상)?\\s*[~∼-]?\\s*)?"
                    + AMOUNT + "\\s*(이하|미만|초과|이상)\\s*(?:분|금액|구간|인\\s*경우)?"
                    + "\\s*[:：]\\s*(?:연\\s*)?(\\d+(?:\\.\\d+)?)(?!\\d|\\s*%?\\s*p)");

    /**
     * 금리가 가장 높은 구간. 0원부터 끝까지 빈틈없이 이어지는 표만 잔액 구간표로 본다.
     * 카드 실적 구간("50만원~100만원미만 : 0.2%, 100만원이상 : 0.4%")처럼 0원에서 시작하지 않는 표는 여기서 걸러진다.
     * 가장 높은 구간이 둘 이상이거나 최고금리와 맞지 않으면 판단하지 않는다.
     */
    static Optional<BalanceTier> highest(String content, BigDecimal maxRate) {
        List<BalanceTier> tiers = parse(content);
        if (tiers.size() < 2 || !isContinuous(tiers)) {
            return Optional.empty();
        }
        BigDecimal highestRate = tiers.stream().map(BalanceTier::rate).max(Comparator.naturalOrder()).orElseThrow();
        List<BalanceTier> highest = tiers.stream().filter(tier -> tier.rate().compareTo(highestRate) == 0).toList();
        if (highest.size() != 1 || maxRate == null || highestRate.compareTo(maxRate) > 0) {
            return Optional.empty();
        }
        return Optional.of(highest.getFirst());
    }

    boolean contains(Long rangeMin, Long rangeMax) {
        return (rangeMin == null ? 0 : rangeMin) >= min
                && (max == null || rangeMax != null && rangeMax <= max);
    }

    private static List<BalanceTier> parse(String content) {
        List<BalanceTier> tiers = new ArrayList<>();
        Matcher matcher = TIER_PATTERN.matcher(content == null ? "" : content);
        while (matcher.find()) {
            Long lower = matcher.group(1) == null ? null : LlmEnrichmentMerger.amountOf(matcher.group(1), matcher.group(2));
            long amount = LlmEnrichmentMerger.amountOf(matcher.group(3), matcher.group(4));
            BigDecimal rate = new BigDecimal(matcher.group(6));
            if (matcher.group(5).equals("이하") || matcher.group(5).equals("미만")) {
                // "1원~1천만원이하"의 1원은 하한이 없다는 뜻이다.
                tiers.add(new BalanceTier(lower == null || lower <= 1 ? 0 : lower, amount, rate));
            }
            else if (lower == null) {
                tiers.add(new BalanceTier(amount, null, rate));
            }
        }
        tiers.sort(Comparator.comparingLong(BalanceTier::min));
        return tiers;
    }

    private static boolean isContinuous(List<BalanceTier> tiers) {
        if (tiers.getFirst().min() != 0 || tiers.getLast().max() != null) {
            return false;
        }
        for (int i = 1; i < tiers.size(); i++) {
            if (!Long.valueOf(tiers.get(i).min()).equals(tiers.get(i - 1).max())) {
                return false;
            }
        }
        return true;
    }
}

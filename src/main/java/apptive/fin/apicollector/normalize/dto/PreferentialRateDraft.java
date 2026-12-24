package apptive.fin.apicollector.normalize.dto;

import apptive.fin.apicollector.global.util.TextMatch;
import apptive.fin.apicollector.product.KeywordValueEnum;
import lombok.Builder;

import java.math.BigDecimal;

@Builder(toBuilder = true)
public record PreferentialRateDraft(
        KeywordValueEnum keywordCode,
        BigDecimal rate,
        String description,
        Integer minAge,
        Integer maxAge,
        // 이 우대가 적용되는 저축 기간(개월, 양 끝 포함). 둘 다 null이면 모든 기간에 적용된다.
        Integer minTermMonths,
        Integer maxTermMonths
) {

    public boolean appliesToTerm(Integer saveTerm) {
        return saveTerm == null
                || (minTermMonths == null || minTermMonths <= saveTerm)
                && (maxTermMonths == null || saveTerm <= maxTermMonths);
    }

    public boolean matchesKeywordCondition() {
        return switch (keywordCode) {
            case BANK_SALARY_TRANSFER -> containsAny(description, "급여", "월급", "salary");
            case BANK_CARD_USAGE -> containsAny(description, "카드", "체크카드", "신용카드", "결제실적", "전월결제", "card", "payment");
            case BANK_AUTO_TRANSFER -> containsAny(description, "자동이체", "자동 이체");
            case BANK_MARKETING -> containsAny(description, "마케팅", "상품서비스", "개인정보", "개인(신용)정보", "수집이용", "동의");
            // "미보유"는 넣지 않는다. FSS 캐시에 "정기예금 미보유" 같은 BANK_ETC가 있어 ETC 판정이 뒤집힌다.
            case BANK_FIRST_TRANSACTION -> containsAny(description, "첫거래", "첫 거래", "최초거래", "최초 거래", "신규고객", "신규 고객",
                    "순신규", "순 신규", "첫 예금거래", "입출금통장 최초");
            case BANK_REDEPOSIT -> isRedeposit(description);
            case BANK_ONLINE_JOIN -> isOnlineJoin(description);
            // BANK_AGE는 나이 구간(minAge/maxAge)이 있어야 유효하다. 구간 없는 나이 우대는
            // 백엔드가 나이로 필터링할 수 없어 모든 연령에 잘못 합산되므로 BANK_AGE로 인정하지 않는다.
            case BANK_AGE -> minAge != null || maxAge != null;
            // 기타는 백엔드가 달성 가능 금리에 더하지 않으므로, 다른 키워드에 가까운 문구여도 버리지 않고 받는다.
            case BANK_ETC -> true;
            default -> false;
        };
    }

    // 비대면 채널로 "가입"하는 조건만 인정한다. 백엔드가 누구에게나 더하는 우대라서
    // "비대면 채널 이체 실적", "모바일메시지 수신동의" 같은 문구가 섞이면 금리가 부풀려진다.
    public static boolean isOnlineJoin(String value) {
        if (containsAny(value, "비대면금리", "비대면 금리", "online join", "mobile join")) {
            return true;
        }
        return containsAny(value, "인터넷", "스마트폰", "스마트뱅킹", "모바일", "비대면", "온라인")
                && containsAny(value, "가입", "신규")
                && !containsAny(value, "이체", "동의", "알림");
    }

    // "가입일(재예치일)", "신규(재예치)시"처럼 시점을 덧붙인 표현은 재예치 고객 우대가 아니다.
    public static boolean isRedeposit(String value) {
        if (value == null) {
            return false;
        }
        String condition = value.replaceAll("\\(재예치일?\\)|재예치일", "");
        return containsAny(condition, "재예치", "재가입") && !hasAmountOrBalanceCondition(condition);
    }

    private static boolean containsAny(String value, String... tokens) {
        return TextMatch.containsAny(value, tokens);
    }

    private static boolean hasAmountOrBalanceCondition(String value) {
        return containsAny(value, "금액", "잔액", "평잔", "평균잔액", "요구불", "만원", "백만원", "억원");
    }
}

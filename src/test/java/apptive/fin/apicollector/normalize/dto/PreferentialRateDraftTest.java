package apptive.fin.apicollector.normalize.dto;

import apptive.fin.apicollector.product.KeywordValueEnum;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PreferentialRateDraftTest {

    private PreferentialRateDraft draft(KeywordValueEnum keyword, String description) {
        return PreferentialRateDraft.builder()
                .keywordCode(keyword)
                .rate(new BigDecimal("0.1"))
                .description(description)
                .build();
    }

    @Test
    void bankEtc_isAcceptedWhenDescriptionMatchesNoModeledKeyword() {
        // 나머지 BANK_* 어디에도 안 맞는 우대조건 → 기타로 인정
        assertThat(draft(KeywordValueEnum.BANK_ETC, "지점 방문 이벤트 참여 시").matchesKeywordCondition())
                .isTrue();
    }

    @Test
    void bankEtc_isAcceptedEvenWhenDescriptionLooksLikeModeledKeyword() {
        // 버리면 우대조건이 통째로 사라진다. 기타는 달성 가능 금리에 더해지지 않아 남겨도 안전하다.
        assertThat(draft(KeywordValueEnum.BANK_ETC, "자동이체로 3회 이상 납입하고 목표금액 달성").matchesKeywordCondition())
                .isTrue();
    }

    @Test
    void onlineJoin_acceptsVariousChannelWordings() {
        for (String description : List.of(
                "해당 상품을 인터넷/모바일뱅킹을 통해 가입",
                "인터넷(스마트)뱅킹 또는 올원뱅크로 가입",
                "비대면채널 신규시",
                "이벤트금리(비대면금리) 12개월")) {
            assertThat(draft(KeywordValueEnum.BANK_ONLINE_JOIN, description).matchesKeywordCondition()).as(description).isTrue();
        }
    }

    @Test
    void onlineJoin_rejectsConditionsThatOnlyMentionChannel() {
        for (String description : List.of(
                "비대면 채널 이체 실적",
                "모바일뱅킹 금융정보 및 혜택알림 동의 우대이율",
                "스마트폰뱅킹의 상품알리기")) {
            assertThat(draft(KeywordValueEnum.BANK_ONLINE_JOIN, description).matchesKeywordCondition()).as(description).isFalse();
        }
    }

    @Test
    void redeposit_ignoresRedepositDateWording() {
        assertThat(draft(KeywordValueEnum.BANK_REDEPOSIT, "재예치고객").matchesKeywordCondition()).isTrue();
        assertThat(draft(KeywordValueEnum.BANK_REDEPOSIT, "가입일(재예치일)로부터 3개월 이내 주택청약종합저축 보유")
                .matchesKeywordCondition()).isFalse();
    }

    @Test
    void appliesToTerm_treatsBoundsAsInclusiveAndNullAsOpen() {
        PreferentialRateDraft upToYear = draft(KeywordValueEnum.BANK_ETC, "6~12개월").toBuilder()
                .minTermMonths(6).maxTermMonths(12).build();

        assertThat(upToYear.appliesToTerm(3)).isFalse();
        assertThat(upToYear.appliesToTerm(6)).isTrue();
        assertThat(upToYear.appliesToTerm(12)).isTrue();
        assertThat(upToYear.appliesToTerm(24)).isFalse();
        assertThat(upToYear.appliesToTerm(null)).isTrue();
        assertThat(draft(KeywordValueEnum.BANK_ETC, "기간 무관").appliesToTerm(24)).isTrue();
    }

    @Test
    void bankAge_requiresAgeBounds() {
        PreferentialRateDraft withBounds = PreferentialRateDraft.builder()
                .keywordCode(KeywordValueEnum.BANK_AGE).rate(new BigDecimal("0.1"))
                .description("만 19~34세 우대").minAge(19).maxAge(34).build();
        PreferentialRateDraft noBounds = PreferentialRateDraft.builder()
                .keywordCode(KeywordValueEnum.BANK_AGE).rate(new BigDecimal("0.1"))
                .description("나이 우대").build();

        assertThat(withBounds.matchesKeywordCondition()).isTrue();
        // 나이 구간(min/max)이 없으면 BANK_AGE로 인정하지 않는다(단어만으로는 불가)
        assertThat(noBounds.matchesKeywordCondition()).isFalse();
    }

    @Test
    void modeledKeyword_matchesItsOwnTokens() {
        assertThat(draft(KeywordValueEnum.BANK_SALARY_TRANSFER, "급여 이체").matchesKeywordCondition())
                .isTrue();
        assertThat(draft(KeywordValueEnum.BANK_SALARY_TRANSFER, "관련 없는 조건").matchesKeywordCondition())
                .isFalse();
    }

    @Test
    void firstTransaction_matchesSpacedWording() {
        // 은행연합회 공시·LLM 응답은 "첫 거래", "순 신규"처럼 띄어 쓰는 경우가 많다(로컬 실측에서 파서가 전부 버렸다).
        assertThat(draft(KeywordValueEnum.BANK_FIRST_TRANSACTION, "SC제일은행 첫 거래 고객").matchesKeywordCondition()).isTrue();
        assertThat(draft(KeywordValueEnum.BANK_FIRST_TRANSACTION, "최초 거래 고객").matchesKeywordCondition()).isTrue();
        assertThat(draft(KeywordValueEnum.BANK_FIRST_TRANSACTION, "은행 순 신규 고객 우대이율").matchesKeywordCondition()).isTrue();
    }
}

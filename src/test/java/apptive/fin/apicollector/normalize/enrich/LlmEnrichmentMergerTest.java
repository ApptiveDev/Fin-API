package apptive.fin.apicollector.normalize.enrich;

import apptive.fin.apicollector.Source;
import apptive.fin.apicollector.llm.LlmProductEnrichment;
import apptive.fin.apicollector.normalize.dto.PreferentialRateDraft;
import apptive.fin.apicollector.normalize.dto.ProductDraft;
import apptive.fin.apicollector.normalize.dto.ProductPropertyDraft;
import apptive.fin.apicollector.product.KeywordValueEnum;
import apptive.fin.apicollector.product.ProductType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

class LlmEnrichmentMergerTest {

    private final LlmEnrichmentMerger merger = new LlmEnrichmentMerger();

    @Test
    void deposit_fillsMinDepositAmountFromLlmWhenAbsent() {
        ProductDraft result = merger.merge(draft(ProductType.DEPOSIT, null), enrichmentWithMinDeposit(1_000_000L));

        assertThat(result.properties().getFirst().minDepositAmount()).isEqualTo(1_000_000L);
    }

    @Test
    void deposit_prefersDeterministicMinDepositAmountOverLlm() {
        ProductDraft result = merger.merge(draft(ProductType.DEPOSIT, 500_000L), enrichmentWithMinDeposit(1_000_000L));

        assertThat(result.properties().getFirst().minDepositAmount()).isEqualTo(500_000L);
    }

    @Test
    void saving_forcesMinDepositAmountNullEvenIfPresent() {
        // minDepositAmount는 예금 전용 컬럼이다. 적금이면 LLM/기존 값과 무관하게 null이어야 한다.
        ProductDraft result = merger.merge(draft(ProductType.SAVING, 999_999L), enrichmentWithMinDeposit(1_000_000L));

        assertThat(result.properties().getFirst().minDepositAmount()).isNull();
    }

    @Test
    void kfb_keepsOnlyPreferentialRatesWrittenAsPercentInDisclosure() {
        // 공시에 "N%"로 적힌 숫자만 우대금리로 받는다. 최고금리-기본금리로 계산한 2.15, 조건만 있고 숫자가 없는 항목에
        // 지어낸 0.30, "2백만원"의 2처럼 %가 아닌 숫자와 겹치는 2.00은 모두 버린다.
        ProductDraft draft = kfbDraft("마케팅동의 0.10%(신규시) / 첫 거래 고객 (보너스이율0.5%) / 급여이체 실적 충족 시 우대금리 제공 / 잔액 중 2백만원 이하");

        ProductDraft result = merger.merge(draft, enrichmentWithRates(
                rate(KeywordValueEnum.BANK_MARKETING, "0.1", "마케팅동의"),
                rate(KeywordValueEnum.BANK_FIRST_TRANSACTION, "0.50", "첫거래 고객"),
                rate(KeywordValueEnum.BANK_SALARY_TRANSFER, "2.15", "급여이체"),
                rate(KeywordValueEnum.BANK_AUTO_TRANSFER, "0.30", "자동이체"),
                rate(KeywordValueEnum.BANK_CARD_USAGE, "2.00", "카드 실적")
        ));

        assertThat(result.properties().getFirst().preferentialRates())
                .extracting(PreferentialRateDraft::keywordCode)
                .containsExactly(KeywordValueEnum.BANK_MARKETING, KeywordValueEnum.BANK_FIRST_TRANSACTION);
    }

    @Test
    void fss_keepsPreferentialRatesWithoutDisclosureGrounding() {
        // 원문 대조 가드는 KFB 실측으로만 검증했다. FSS 동작은 그대로 둔다.
        ProductDraft result = merger.merge(draft(ProductType.SAVING, null), enrichmentWithRates(
                rate(KeywordValueEnum.BANK_SALARY_TRANSFER, "0.30", "급여이체")
        ));

        assertThat(result.properties().getFirst().preferentialRates()).hasSize(1);
    }

    @Test
    void appliesPreferentialRatesOnlyToMatchingTerm() {
        // The든든예금: "3개월 0.80% / 6, 9개월 0.90% / 12개월 1.15%"
        ProductDraft base = draft(ProductType.DEPOSIT, null);
        ProductPropertyDraft property = base.properties().getFirst();
        ProductDraft draft = base.toBuilder()
                .properties(List.of(
                        property.toBuilder().saveTerm(3).build(),
                        property.toBuilder().saveTerm(12).build(),
                        property.toBuilder().saveTerm(24)
                                .preferentialRates(List.of(rate(KeywordValueEnum.BANK_ETC, "9.99", "규칙 추출"))).build()))
                .build();

        ProductDraft result = merger.merge(draft, enrichmentWithRates(
                rate(KeywordValueEnum.BANK_ONLINE_JOIN, "0.80", "비대면금리").toBuilder().minTermMonths(3).maxTermMonths(3).build(),
                rate(KeywordValueEnum.BANK_ONLINE_JOIN, "1.15", "비대면금리").toBuilder().minTermMonths(12).maxTermMonths(12).build()
        ));

        assertThat(result.properties().get(0).preferentialRates())
                .extracting(PreferentialRateDraft::rate).containsExactly(new BigDecimal("0.80"));
        assertThat(result.properties().get(1).preferentialRates())
                .extracting(PreferentialRateDraft::rate).containsExactly(new BigDecimal("1.15"));
        // LLM이 우대를 냈으면 해당 기간에 맞는 게 없어도 규칙 추출로 되돌아가지 않는다.
        assertThat(result.properties().get(2).preferentialRates()).isEmpty();
    }

    @Test
    void parking_fillsMinDepositAmountAndMaxRateApplicableRangeFromLlm() {
        ProductDraft result = merger.merge(kfbDraft("1천만원 이하 1.50%, 1천만원 초과~1억원 이하 2.00% / 가입금액: 1만원 이상"),
                enrichmentWithRange(10_000L, 10_000_000L, 100_000_000L));

        ProductPropertyDraft property = result.properties().getFirst();
        assertThat(property.minDepositAmount()).isEqualTo(10_000L);
        assertThat(property.maxRateApplicableMinAmount()).isEqualTo(10_000_000L);
        assertThat(property.maxRateApplicableMaxAmount()).isEqualTo(100_000_000L);
    }

    @Test
    void parking_keepsRuleBasedRangeAsPairOverLlmRange() {
        // 공시 최고한도에서 정한 상한이 있으면 LLM 하한을 섞지 않는다. 섞으면 (1천만, 5백만)처럼 뒤집힌 범위가 된다.
        ProductDraft draft = kfbDraft("잔액 중 5백만원 이하의 금액에 대해 우대금리 제공");
        draft = draft.toBuilder()
                .properties(List.of(draft.properties().getFirst().toBuilder()
                        .maxRateApplicableMaxAmount(5_000_000L)
                        .build()))
                .build();

        ProductDraft result = merger.merge(draft, enrichmentWithRange(null, 10_000_000L, 100_000_000L));

        ProductPropertyDraft property = result.properties().getFirst();
        assertThat(property.maxRateApplicableMinAmount()).isNull();
        assertThat(property.maxRateApplicableMaxAmount()).isEqualTo(5_000_000L);
    }

    @Test
    void parking_dropsLlmRangeWhoseAmountIsNotWrittenInDisclosure() {
        // 공시 "50만원까지"를 500만으로 옮긴 실측 오류. 원문에 적힌 금액이면 받는다.
        ProductDraft draft = kfbDraft("1인당 1계좌 가입 가능하며, 우대금리는 잔액 50만원까지 제공");

        assertThat(merger.merge(draft, enrichmentWithRange(null, null, 5_000_000L))
                .properties().getFirst().maxRateApplicableMaxAmount()).isNull();
        assertThat(merger.merge(draft, enrichmentWithRange(null, null, 500_000L))
                .properties().getFirst().maxRateApplicableMaxAmount()).isEqualTo(500_000L);
    }

    @Test
    void parking_dropsLlmRangeWhenProductHasSingleRate() {
        ProductDraft draft = kfbDraft("예치 한도 1천만원 초과 시 이자금액은 예치 한도 산정에서 제외", property -> property
                .baseRate(new BigDecimal("1.00"))
                .maxRate(new BigDecimal("1.00")));

        assertThat(merger.merge(draft, enrichmentWithRange(null, null, 10_000_000L))
                .properties().getFirst().maxRateApplicableMaxAmount()).isNull();
    }

    @Test
    void parking_dropsLlmRangeEqualToDepositLimit() {
        ProductDraft draft = kfbDraft("가입금액: 1만원 이상 500만원 이하", property -> property
                .baseRate(new BigDecimal("1.50"))
                .maxRate(new BigDecimal("3.90"))
                .maxDepositAmount(5_000_000L));

        assertThat(merger.merge(draft, enrichmentWithRange(null, null, 5_000_000L))
                .properties().getFirst().maxRateApplicableMaxAmount()).isNull();
    }

    // 문구는 모두 KFB 공시 원문이다.
    @Test
    void parking_replacesLlmRangeOutsideHighestBalanceTier() {
        // 365파킹통장: LLM이 가운데 구간을 고른다.
        String first = "-예금잔액1원~1천만원이하 : 2.35%\n-1천만원초과~1억원이하 : 1.95%\n-1억원초과 : 0.01%";
        assertMaxRateRange(first, "2.35", 10_000_000L, 100_000_000L, null, 10_000_000L);
        // 씨드모아(고액우대): 마지막 구간이 가장 높고 "%"가 없다.
        String last = "잔액이 5천만원 미만인 경우 : 1.80\n잔액이 5천만원 이상인 경우 : 2.00\n우대금리 최고 연 2.0%";
        assertMaxRateRange(last, "4.00", null, 50_000_000L, 50_000_000L, null);
        // Sh매일받는통장: LLM이 비워 두거나 하한을 빠뜨린다.
        String middle = "Ⅰ.1천만원이하 : 1.50%\nⅡ.1천만원초과 1억원이하 : 2.00%\nⅢ.1억원초과 : 0.10%";
        assertMaxRateRange(middle, "3.00", null, null, 10_000_000L, 100_000_000L);
        assertMaxRateRange(middle, "3.00", null, 100_000_000L, 10_000_000L, 100_000_000L);
    }

    @Test
    void parking_keepsLlmRangeInsideHighestBalanceTier() {
        // BNK파킹통장: 최고 구간은 5천만원 이하지만 이벤트 우대가 1백만원까지만 붙는다.
        String content = "- 5천만원 이하: 연 2.30%\n- 5천만원 초과 ~ 1억원 이하: 연 2.00%\n- 1억원 초과: 연 0.01%\n[이벤트②] 1백만원 이하 금액 우대 이벤트 2.20%";

        assertMaxRateRange(content, "5.20", null, 1_000_000L, null, 1_000_000L);
    }

    @Test
    void parking_ignoresTiersThatAreNotBalanceTiers() {
        // 카드 실적 구간은 0원에서 시작하지 않는다.
        assertMaxRateRange("①50만원~100만원미만:연0.2%\n②100만원이상:연0.4%", "4.00", null, null, null, null);
        // 금리가 같은 구간이 둘이면 LLM 값을 쓴다(Sh평생주거래우대통장).
        String tied = "Ⅰ.매일최종잔액 100만원이하 : 0.05%\nⅡ.매일최종잔액 100만원초과 300만원이하 : 0.10%\nⅢ.매일최종잔액 300만원 초과 : 0.10%";
        assertMaxRateRange(tied, "0.20", 1_000_000L, 3_000_000L, 1_000_000L, 3_000_000L);
    }

    private void assertMaxRateRange(String content, String maxRate, Long llmMin, Long llmMax, Long expectedMin, Long expectedMax) {
        ProductDraft draft = kfbDraft(content, property -> property
                .baseRate(new BigDecimal("0.01"))
                .maxRate(new BigDecimal(maxRate)));

        ProductPropertyDraft result = merger.merge(draft, enrichmentWithRange(null, llmMin, llmMax)).properties().getFirst();
        assertThat(result.maxRateApplicableMinAmount()).isEqualTo(expectedMin);
        assertThat(result.maxRateApplicableMaxAmount()).isEqualTo(expectedMax);
    }

    @Test
    void parking_keepsLlmMinDepositOnlyWhenWrittenAsMinimumDeposit() {
        assertThat(minDepositOf("가입금액: 1만원 이상 500만원 이하", 10_000L)).isEqualTo(10_000L);
        assertThat(minDepositOf("실명의 개인 / 계좌당 가입 최저한도 : 100만원", 1_000_000L)).isEqualTo(1_000_000L);
        // 실측 오류: 잔액 구간의 시작 금액, 지정금액
        assertThat(minDepositOf("-예금잔액1원~1천만원이하 : 2.35%", 1L)).isNull();
        assertThat(minDepositOf("1인1계좌 / 최소지정금액 :1천만원 / 최대 고객지정금액 : 10억원", 10_000_000L)).isNull();
    }

    private Long minDepositOf(String content, Long llmMinDeposit) {
        return merger.merge(kfbDraft(content), enrichmentWithRange(llmMinDeposit, null, null))
                .properties().getFirst().minDepositAmount();
    }

    @Test
    void nonParking_ignoresLlmMaxRateApplicableRange() {
        ProductDraft result = merger.merge(draft(ProductType.DEPOSIT, null), enrichmentWithRange(null, 10_000_000L, 100_000_000L));

        ProductPropertyDraft property = result.properties().getFirst();
        assertThat(property.maxRateApplicableMinAmount()).isNull();
        assertThat(property.maxRateApplicableMaxAmount()).isNull();
    }

    private ProductDraft kfbDraft(String content) {
        return kfbDraft(content, property -> property);
    }

    private ProductDraft kfbDraft(String content, UnaryOperator<ProductPropertyDraft.ProductPropertyDraftBuilder> customizer) {
        return ProductDraft.builder()
                .rawId(1L)
                .rawSource(Source.KFB)
                .normalizerVersion(1)
                .sourceCode("KFB")
                .type(ProductType.PARKING)
                .productCode("KFB:PARKING:001:파킹통장")
                .productName("파킹통장")
                .content(content)
                .properties(List.of(customizer.apply(ProductPropertyDraft.builder()
                        .providerCode("001")
                        .providerName("테스트은행"))
                        .build()))
                .build();
    }

    private PreferentialRateDraft rate(KeywordValueEnum keyword, String rate, String description) {
        return PreferentialRateDraft.builder()
                .keywordCode(keyword)
                .rate(new BigDecimal(rate))
                .description(description)
                .build();
    }

    private LlmProductEnrichment enrichmentWithRates(PreferentialRateDraft... rates) {
        return new LlmProductEnrichment(
                null, List.of(), null, null, null, null, null, null, null,
                false, false, null, null, null, null, null, false, false, null, List.of(), List.of(rates), null, null);
    }

    private ProductDraft draft(ProductType type, Long existingMinDepositAmount) {
        return ProductDraft.builder()
                .rawId(1L)
                .rawSource(Source.FSS)
                .normalizerVersion(1)
                .sourceCode("FSS")
                .type(type)
                .productCode("FSS:PRODUCT:001:ABC")
                .productName("상품")
                .content("원문 설명")
                .properties(List.of(ProductPropertyDraft.builder()
                        .providerCode("001")
                        .providerName("테스트은행")
                        .minDepositAmount(existingMinDepositAmount)
                        .build()))
                .build();
    }

    private LlmProductEnrichment enrichmentWithRange(Long minDepositAmount, Long rangeMin, Long rangeMax) {
        return new LlmProductEnrichment(
                null, List.of(), null, null, minDepositAmount, null, null, null, null,
                false, false, null, null, null, null, null, false, false, null, List.of(), List.of(), rangeMin, rangeMax);
    }

    private LlmProductEnrichment enrichmentWithMinDeposit(Long minDepositAmount) {
        return new LlmProductEnrichment(
                null, List.of(), null, null, minDepositAmount, null, null, null, null,
                false, false, null, null, null, null, null, false, false, null, List.of(), List.of(), null, null);
    }
}
